package cn.shishu.core

import kotlinx.serialization.encodeToString
import java.security.MessageDigest

object TaskQueue {
    val terminal = setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED, TaskStatus.STALE)
    val runnable = setOf(TaskStatus.QUEUED, TaskStatus.WAITING_NETWORK, TaskStatus.INTERRUPTED)
    fun digest(s: Snapshot, id: String): String {
        val i = s.item(id)
        val data = listOf(i.inputVersion, i.title, i.text, i.work, i.annotation, i.collection, i.kind, i.knowledge, i.methods, i.source, i.reason,
            s.links.filter { it.itemId == id }).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256").digest(data.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    private fun globalEvidenceDigest(s: Snapshot): String = MessageDigest.getInstance("SHA-256")
        .digest(codec.encodeToString(s.evidenceEvents()).toByteArray()).joinToString("") { "%02x".format(it) }
    fun enqueue(s: Snapshot, kind: TaskKind, itemId: String? = null, request: String = "", automatic: Boolean = false): Snapshot {
        require(!Captures.blocked(s, itemId)) { "请先确认图片范围并完成收录" }
        require(kind !in setOf(TaskKind.REVIEW, TaskKind.KNOWLEDGE)) { "请从绑定分析的核对会话发送" }
        val item = itemId?.let(s::item)
        require(item?.archived != true) { "来源已归档，请在新条目发起任务" }
        if (automatic) require(s.preferences.autoAnalysis && s.preferences.autoConsent) { "尚未授权自动联网" }
        if (kind == TaskKind.ORGANIZE && s.tasks.any { it.kind == kind && it.itemId == itemId && it.inputVersion == item?.inputVersion &&
                it.status !in setOf(TaskStatus.STALE, TaskStatus.CANCELLED) }) return s
        require(request.length <= 6000)
        val task = StudyTask(kind = kind, itemId = itemId, inputVersion = item?.inputVersion ?: 0,
            inputDigest = itemId?.let { digest(s, it) } ?: if (kind == TaskKind.SUMMARY) globalEvidenceDigest(s) else "", contextEpoch = s.preferences.contextEpoch, catalogRevision = s.catalogRevision, request = request, automatic = automatic)
        val messages = if (kind in setOf(TaskKind.HINT, TaskKind.EXPLAIN, TaskKind.ANALYZE, TaskKind.SEARCH, TaskKind.SUMMARY))
            s.messages + Message(itemId = itemId, role = "user", text = if (kind == TaskKind.SUMMARY) "总结所选范围内的学习证据" else request, task = kind) +
                Message(id = task.responseId, itemId = itemId, role = "assistant", text = "", task = kind, status = "排队 · 内容不完整") else s.messages
        return s.copy(tasks = s.tasks + task, messages = messages)
    }
    /** Reconciliation is part of the same local transaction as each edit/import. */
    fun reconcile(before: Snapshot, candidate: Snapshot, configured: (TaskKind) -> Boolean = { true }, online: Boolean = true): Snapshot {
        var s = CatalogState.reconcile(before, Knowledge.refreshEvaluated(ErrorFeedback.preserveExclusions(before, candidate)))
        if (before.preferences.autoAnalysis && before.preferences.autoConsent && (!s.preferences.autoAnalysis || !s.preferences.autoConsent))
            s = s.copy(receipts = s.receipts.map { it.copy(transcriptionAllowed = false) })
        val oldItems = before.items.associateBy { it.id }
        val oldLinks = before.links.groupBy { it.itemId }
        val newLinks = s.links.groupBy { it.itemId }
        if (before.preferences.memoryEnabled != s.preferences.memoryEnabled) {
            s = s.copy(preferences = s.preferences.copy(contextEpoch = maxOf(now(), before.preferences.contextEpoch + 1)), messages = Learning.invalidateSummaries(s))
            val receipts = s.receipts.mapNotNull { it.taskId }.toSet()
            s = s.copy(tasks = s.tasks.map { if (it.id in receipts && it.possiblySent && it.intakeDispatchStamp.isNotEmpty() && it.contextEpoch == before.preferences.contextEpoch && it.stage == TaskStage.REQUEST)
                it.copy(contextEpoch = s.preferences.contextEpoch) else it })
        }
        if (MethodObservationInput.enabled(before) && !MethodObservationInput.enabled(s)) s = MethodObservationInput.revoke(before, s)
        if (s.methodAttempts != before.methodAttempts && s.items == before.items && s.knowledgePoints == before.knowledgePoints && s.links == before.links) {
            val current = s.items.mapNotNull { it.currentIntakeId }.toSet()
            val intakes = s.receipts.filter { it.id in current }.mapNotNull { it.taskId }.toSet()
            val rebound = s.tasks.filter { it.id in intakes && it.stage == TaskStage.REQUEST && it.status !in terminal &&
                it.contextEpoch == before.preferences.contextEpoch && it.catalogRevision == before.catalogRevision }.map { it.id }.toSet()
            val inFlight = s.tasks.filter { it.id in rebound && it.possiblySent }.map { it.id }.toSet()
            s = s.copy(tasks = s.tasks.map { if (it.id in rebound) it.copy(contextEpoch = s.preferences.contextEpoch, catalogRevision = s.catalogRevision) else it },
                receipts = s.receipts.map { if (it.taskId in inFlight) it.copy(directoryAllowed = false) else it })
        }
        // Media roles/additions also invalidate requests even when the text editor wasn't used.
        s = s.copy(items = s.items.map { item ->
            val old = oldItems[item.id]
            if (old != null && item.inputVersion == old.inputVersion && oldLinks[item.id].orEmpty() != newLinks[item.id].orEmpty())
                item.copy(inputVersion = old.inputVersion + 1) else item
        })
        if (candidate.knowledgeHistory == before.knowledgeHistory) s.items.filter { item -> !item.archived && (item.id !in oldItems || oldItems[item.id]?.knowledge != item.knowledge) }
            .forEach { s = Knowledge.sync(s, it.id) }
        s = CatalogState.reconcile(before, s)
        s = Captures.settle(s)
        val completedCaptures = s.captures.filter { c -> c.state == CaptureState.CLOSED && before.captures.any { it.id == c.id && it.state != CaptureState.CLOSED } }.associateBy { it.itemId }
        val changed = s.items.filter { i -> !i.archived && !i.generated && (i.id !in oldItems || oldItems[i.id]?.inputVersion != i.inputVersion || completedCaptures[i.id]?.let { it.baseVersion != i.inputVersion } == true) }
        s = s.copy(tasks = s.tasks.map { t ->
            if (t.status in terminal) t else when {
                t.automatic && (!s.preferences.autoAnalysis || !s.preferences.autoConsent) -> t.copy(status = TaskStatus.CANCELLED, error = "自动模式已关闭", lease = "")
                !validInput(s, t) -> t.copy(status = TaskStatus.STALE, error = t.error.ifBlank { "资料或记忆来源已变更，请按新版本发起任务" }, lease = "")
                Captures.blocked(s, t.itemId) && t.status in runnable + setOf(TaskStatus.RUNNING, TaskStatus.WAITING_CONFIG) -> t.copy(status = TaskStatus.WAITING_CAPTURE, lease = "", generation = t.generation + 1,
                    captureResumeStatus = if (t.status == TaskStatus.RUNNING) { if ((t.manualRetry || t.possiblySent) && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK)) TaskStatus.FAILED else TaskStatus.INTERRUPTED } else t.status,
                    error = "收录会话尚未结束，暂不联网；长请求中断后需手动重试")
                t.status == TaskStatus.WAITING_CAPTURE && !Captures.blocked(s, t.itemId) -> t.copy(status = t.captureResumeStatus ?: TaskStatus.QUEUED, captureResumeStatus = null,
                    error = if (t.captureResumeStatus == TaskStatus.FAILED) "编辑结束；长请求需手动重试（可能再次计费）" else "")
                t.status in runnable + TaskStatus.WAITING_CONFIG && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK) && !configured(if (t.stage == TaskStage.CHECK) TaskKind.CHECK else t.kind) -> t.copy(status = TaskStatus.WAITING_CONFIG, error = "请配置此任务的提供商和密钥")
                t.status in runnable + TaskStatus.WAITING_CONFIG && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK) && !online -> t.copy(status = TaskStatus.WAITING_NETWORK, error = "等待网络连接")
                t.status in setOf(TaskStatus.WAITING_CONFIG, TaskStatus.WAITING_NETWORK) -> t.copy(status = TaskStatus.QUEUED, error = "")
                else -> t
            }
        })
        completedCaptures.values.forEach { session -> s = Intakes.finish(s, session) }
        s = AutomaticMethods.afterHintChange(before, s)
        if (s.items != before.items || s.receipts != before.receipts || s.tasks != before.tasks || s.dialogues != before.dialogues || s.links != before.links ||
            s.preferences != before.preferences || s.events != before.events || s.captures != before.captures || s.pendingImages != before.pendingImages)
            s = ErrorEvidence.withdrawInvalid(s)
        s = s.copy(tasks = s.tasks.map { t -> if (t.status == TaskStatus.QUEUED && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK) && !configured(if (t.stage == TaskStage.CHECK) TaskKind.CHECK else t.kind)) t.copy(status = TaskStatus.WAITING_CONFIG)
            else if (t.status == TaskStatus.QUEUED && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK) && !online) t.copy(status = TaskStatus.WAITING_NETWORK) else t })
        val editedIds = changed.filter { item -> item.id in oldItems }.map { it.id }.toSet()
        val invalidSummaries = s.tasks.filter { it.kind == TaskKind.SUMMARY && !validInput(s, it) }.map { it.responseId }.toSet()
        s = s.copy(messages = s.messages.map { if (it.id in invalidSummaries || it.task == TaskKind.SUMMARY && it.citations.any(editedIds::contains)) it.copy(status = "来源已变更，历史总结已失效") else it })
        val inactiveResponses = s.tasks.filter { it.status in setOf(TaskStatus.CANCELLED, TaskStatus.STALE, TaskStatus.PAUSED) }.associateBy { it.responseId }
        return AutomaticMethods.invalidateSummaries(before, CatalogState.reconcile(before,s.copy(messages = s.messages.map { m -> inactiveResponses[m.id]?.let { m.copy(status = "${it.status.displayName()} · 内容不完整") } ?: m })))
    }
    fun validInput(s: Snapshot, task: StudyTask): Boolean =
        ((task.itemId == null && (task.kind != TaskKind.SUMMARY || task.inputDigest == globalEvidenceDigest(s))) || task.itemId != null && s.items.any { it.id == task.itemId && !it.archived && it.inputVersion == task.inputVersion } && digest(s, task.itemId) == task.inputDigest) &&
        (task.contextEpoch == s.preferences.contextEpoch || localReceipt(s, task)) &&
        (task.kind !in setOf(TaskKind.ORGANIZE, TaskKind.KNOWLEDGE) || task.catalogRevision == s.catalogRevision || localReceipt(s, task)) &&
        (task.kind != TaskKind.KNOWLEDGE || task.knowledgeSources.all { source -> s.items.any { it.id == source.itemId && !it.archived && it.inputVersion == source.inputVersion } &&
            !Captures.blocked(s,source.itemId) && digest(s,source.itemId) == source.digest }) && (task.kind != TaskKind.REVIEW || s.dialogues.any { it.id == task.dialogueId && it.revision == task.dialogueRevision && Dialogues.current(s, it) })
    private fun localReceipt(s: Snapshot, task: StudyTask) = task.kind == TaskKind.ORGANIZE && task.artifact.isNotBlank() && task.stage != TaskStage.REQUEST && s.receipts.any { it.taskId == task.id }
    fun markDispatch(s: Snapshot, id: String, lease: String, prepared: StudyTask? = null): Snapshot {
        require(owns(s, id, lease)) { "资料、授权或处理阶段已变化，未发送" }
        val task = s.tasks.single { it.id == id }
        require(prepared == null || prepared.id == id && prepared.methodConsentEpoch == task.methodConsentEpoch &&
            prepared.catalogRevision == task.catalogRevision && prepared.inputDigest == task.inputDigest) { "组装请求后授权或目录发生变化，本次未发送" }
        require(task.stage == TaskStage.REQUEST && !task.possiblySent && task.artifact.isBlank()) { "这次请求可能已发出；请明确重试" }
        val intake = s.receipts.singleOrNull { it.taskId == id }
        intake?.let { receipt ->
            require(receipt.sourceId == task.itemId && receipt.id == s.item(receipt.sourceId).currentIntakeId && receipt.version == task.inputVersion &&
                receipt.digest == task.inputDigest && receipt.images == ImageInputs.sources(s, receipt.sourceId)) { "本次授权的题目或图片顺序已变，未发送" }
        }
        val workStamp = intake?.let { receipt -> s.item(receipt.sourceId).takeIf { it.isStudentInput() }?.let { receipt.workStamp(it.work) } }
        return update(s, task.copy(possiblySent = true, intakeDispatchStamp = intake?.dispatchStamp().orEmpty(), dispatchedWorkDigest = workStamp.orEmpty(),
            methodScope = MethodObservationInput.scope(s, task)))
    }
    fun owns(s: Snapshot, taskId: String, lease: String): Boolean = s.tasks.any { it.id == taskId && it.lease == lease &&
        it.status == TaskStatus.RUNNING && !Captures.blocked(s, it.itemId) && validInput(s, it) && (!it.automatic || s.preferences.autoAnalysis && s.preferences.autoConsent) }
    fun claim(s: Snapshot, id: String, lease: String, time: Long = now(), expectedGeneration: Int? = null, expectedStage: TaskStage? = null): Snapshot {
        val t = s.tasks.firstOrNull { it.id == id } ?: return s
        if (expectedGeneration != null && t.generation != expectedGeneration || expectedStage != null && t.stage != expectedStage) return s
        if (t.status == TaskStatus.WAITING_NETWORK || t.automatic && (!s.preferences.autoConsent || !s.preferences.autoAnalysis) || Captures.blocked(s, t.itemId) || t.status !in runnable || t.nextAttemptAt > time || !validInput(s, t)) return s
        val network = t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK)
        if (network && t.attempts >= t.maxAttempts) return update(s, t.copy(status = TaskStatus.FAILED, error = "已到重试上限，请手动确认后重试"))
        val manual = network && runCatching { RequestPolicy.isLong(s.provider(if (t.stage == TaskStage.CHECK) TaskKind.CHECK else t.kind)) }.getOrDefault(false)
        return update(s, t.copy(status = TaskStatus.RUNNING, lease = lease, attempts = t.attempts + if (network) 1 else 0, error = "", updatedAt = time,
            startedAt = time, phaseDetail = if (network) "正在连接模型；暂未收到内容不代表故障" else "正在保存结果", manualRetry = manual))
    }
    fun update(s: Snapshot, task: StudyTask) = s.copy(tasks = s.tasks.map { if (it.id == task.id) task else it })
    fun checkpoint(s: Snapshot, id: String, lease: String, artifact: String, stage: TaskStage): Snapshot {
        if (!owns(s, id, lease)) return s
        OutputPolicy.requireArtifact(artifact)
        val t = s.tasks.first { it.id == id }
        return update(s, t.copy(artifact = artifact, stage = stage, updatedAt = now()))
    }
    fun partial(s: Snapshot, id: String, lease: String, text: String): Snapshot {
        if (!owns(s, id, lease)) return s
        OutputPolicy.requireText(text)
        val t = s.tasks.first { it.id == id }
        if (t.kind == TaskKind.ORGANIZE && s.receipts.any { it.taskId == id }) return s
        // Structured tasks also keep raw partial output; it is never applied as a completed result.
        val messages = if (s.messages.any { it.id == t.responseId }) s.messages else s.messages +
            Message(id = t.responseId, itemId = t.itemId, role = "assistant", text = "", task = t.kind)
        return s.copy(messages = messages.map { if (it.id == t.responseId) it.copy(text = text, status = "处理中 · 内容不完整") else it })
    }
    fun progress(s: Snapshot, id: String, lease: String, detail: String): Snapshot {
        if (!owns(s, id, lease)) return s
        val t = s.tasks.first { it.id == id }
        return update(s, t.copy(phaseDetail = detail.take(300)))
    }
    fun stop(s: Snapshot, id: String, paused: Boolean = false): Snapshot {
        val t = s.tasks.firstOrNull { it.id == id } ?: return s
        if (t.status in terminal) return s
        val state = if (paused) TaskStatus.PAUSED else TaskStatus.CANCELLED
        return update(s, t.copy(status = state, lease = "", updatedAt = now(), error = if (paused) "用户暂停" else "用户取消")).let { next ->
            next.copy(messages = next.messages.map { if (it.id == t.responseId) it.copy(status = "${if (paused) "已暂停" else "已取消"} · 内容不完整") else it })
        }
    }
    fun retry(s: Snapshot, id: String): Snapshot {
        val t = s.tasks.first { it.id == id }
        require(t.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED, TaskStatus.INTERRUPTED, TaskStatus.WAITING_CONFIG)) { "此任务不需要重试；取消任务请重新发起" }
        require(!Captures.blocked(s, t.itemId)) { "请先完成收录" }
        require(validInput(s, t)) { "输入已修改，请发起新任务" }
        return update(s, t.copy(status = TaskStatus.QUEUED, possiblySent = t.possiblySent && t.intakeDispatchStamp.isNotEmpty() && t.stage != TaskStage.REQUEST,
            methodScope = if (t.stage == TaskStage.REQUEST) emptyMap() else t.methodScope,
            attempts = 0, nextAttemptAt = 0, error = "", lease = "", generation = t.generation + 1))
    }
    fun fail(s: Snapshot, id: String, lease: String, error: String, retryable: Boolean, time: Long = now()): Snapshot {
        if (!owns(s, id, lease)) return s
        val t = s.tasks.first { it.id == id }; val retry = retryable && !t.possiblySent && !t.manualRetry && !error.contains("超时") && t.attempts < t.maxAttempts && s.receipts.none { it.taskId == id }
        return update(s, t.copy(status = if (retry) TaskStatus.INTERRUPTED else TaskStatus.FAILED, error = error.take(2000), lease = "",
            updatedAt = time, nextAttemptAt = if (retry) time + 30_000L * (1L shl (t.attempts - 1).coerceIn(0, 4)) else 0)).let { next ->
            next.copy(messages = next.messages.map { if (it.id == t.responseId) it.copy(status = "请求中断 · 内容不完整") else it })
        }
    }
    fun recover(s: Snapshot): Snapshot = Captures.recover(s).copy(tasks = s.tasks.map { t ->
        if (t.status == TaskStatus.RUNNING) t.copy(status = if (t.possiblySent && t.stage == TaskStage.REQUEST || t.manualRetry || t.attempts >= t.maxAttempts && t.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK)) TaskStatus.FAILED else TaskStatus.INTERRUPTED,
            lease = "", error = if (t.manualRetry || t.possiblySent) "模型请求被系统中断；已保存部分保留，请手动重试（可能再次计费）" else "系统中断；已保存阶段会复用，未完成请求可能重新计费", updatedAt = now()) else t
    }, messages = s.messages.map { if (it.status == "进行中" || it.status.startsWith("处理中")) it.copy(status = "系统中断 · 内容不完整") else it })
}
