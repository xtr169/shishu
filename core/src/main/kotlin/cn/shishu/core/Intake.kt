package cn.shishu.core

import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable enum class BodyState { PENDING, SAVED, SKIPPED }
@Serializable data class IntakeTarget(val itemId: String, val position: Int, val printedNumber: String? = null,
    val body: BodyState = BodyState.PENDING, val uncertainty: String = "", val nodeIds: List<String> = emptyList(), val nodeVersions: Map<String,Long> = emptyMap(), val linksSettled: Boolean = false,
    val transcriptChecked: Boolean = false, val methodQuestionKey: String? = null, val methodBodyKey: String = "",
    val linkBindings: Map<ReviewKind, Map<String, String>> = emptyMap(), val deniedLinks: Map<ReviewKind, Set<String>> = emptyMap(),
    val splitFrom: String? = null, val mergedInto: String? = null) {
    val label get() = printedNumber?.let { "第${it}题" } ?: "本页第 ${position + 1} 处 · 原题号未识别"
}
@Serializable data class IntakeReceipt(val id: String, val sourceId: String, val version: Long, val digest: String,
    val images: List<ImageSource>, val taskId: String? = null, val localReason: String = "", val createdAt: Long = now(),
    val targets: List<IntakeTarget> = emptyList(), val directoryAllowed: Boolean = true, val directoryNote: String = "", val revision: Long = 1,
    val transcriptionAllowed: Boolean = true, val responseDigest: String = "", val methodSitting: MethodSitting? = null,
    val directoryScope: Map<String, Long>? = null, val defaultAdoption: Boolean = false, val localSegments: Set<String> = emptySet(),
    val revisions: List<IntakeEditRecord> = emptyList())

internal fun IntakeReceipt.dispatchStamp() = transcriptDigest("$id:$sourceId:$taskId:$version:$digest:" + images.joinToString(";") { "${it.mediaId}:${it.effectiveMediaId}:${it.cropVersion}" })
internal fun IntakeReceipt.workStamp(work: String) = transcriptDigest("${dispatchStamp()}\u0000$work")

object Intakes {
    fun finish(s: Snapshot, session: CaptureSession): Snapshot {
        val item = s.item(session.itemId)
        require(session.state == CaptureState.CLOSED && !Captures.blocked(s, item.id))
        if (s.receipts.any { it.id == session.id } || session.baseVersion == item.inputVersion) return s
        val consent = s.preferences.autoAnalysis && s.preferences.autoConsent
        val queued = if (consent) TaskQueue.enqueue(s, TaskKind.ORGANIZE, item.id, automatic = true) else s
        val task = (queued.tasks - s.tasks.toSet()).singleOrNull()
        require(!consent || task != null) { "相同输入已有整理记录，未重复提交" }
        val granted = task != null && item.kind == ItemKind.QUESTION && item.collection != ItemCollection.NOTE && MethodObservationInput.enabled(s)
        val previous = s.receipts.singleOrNull { it.id == item.currentIntakeId }?.methodSitting ?: methodSitting(s, item)
        val separate = s.methodAttempts.lastOrNull { it.itemId == item.id && it.newSitting && it.time >= (previous?.time ?: 0) }
        val sitting = if (granted) separate?.let { MethodSitting(it.id, it.time, it.sampleKey) } ?: previous ?: s.methodAttempts.lastOrNull { it.itemId == item.id && it.origin != EvidenceOrigin.AI_INFERENCE &&
            it.work.isNotBlank() && it.work == item.work }?.let { MethodSitting(it.id, it.time, it.sampleKey) }
            ?: MethodSitting(newId(), session.finishedAt.takeIf { it > 0 } ?: now(), MethodLearning.sampleKey(s, item.id)) else null
        val receipt = IntakeReceipt(session.id, item.id, item.inputVersion, TaskQueue.digest(s, item.id), Dialogues.images(s,item.id),
            task?.id, if (consent) "" else "本次只存本机，未授权自动整理", methodSitting = sitting)
        return queued.copy(tasks = if (!granted) queued.tasks else queued.tasks.map { if (it == task) it.copy(methodConsentEpoch = s.preferences.methodConsentEpoch) else it },
            receipts = s.receipts + receipt, items = queued.items.map { if (it.id == item.id) it.copy(currentIntakeId = receipt.id) else it })
    }
    fun put(s: Snapshot, receipt: IntakeReceipt) = s.copy(receipts = s.receipts.map { if (it.id == receipt.id) receipt else it })
    fun validate(s: Snapshot) {
        val receipts = s.receipts.associateBy { it.id }; val items = s.items.associateBy { it.id }; val media = s.media.map { it.id }.toSet()
        val tasks = s.tasks.associateBy { it.id }; val bound = s.receipts.mapNotNull { it.taskId }
        require(bound.distinct().size == bound.size && s.items.all { it.currentIntakeId == null || receipts[it.currentIntakeId]?.sourceId == it.id }) { "回执来源绑定错误" }
        val dialogues=s.dialogues.groupBy { it.sourceTaskId to it.itemId }
        s.receipts.forEach { receipt ->
            IntakeRevisions.validate(s, receipt)
            if(receipt.targets.isNotEmpty()) {
                val dialogue=dialogues[receipt.taskId to receipt.sourceId]?.singleOrNull()
                require(dialogue!=null && dialogue.images==receipt.images && dialogue.targets.map { it.itemId }==receipt.targets.map { it.itemId } &&
                    receipt.localSegments.size <= 100 && receipt.localSegments.all { id -> dialogue.fields.any { it.id == id && it.kind == ReviewKind.SEGMENT } } &&
                    receipt.targets.all { target -> (!target.transcriptChecked || target.body == BodyState.SAVED) &&
                        (target.body != BodyState.SAVED || dialogue.targets.getOrNull(target.position)?.version != null) &&
                        (transcriptKinds + ReviewKind.TEXT).all { kind -> dialogue.fields.count { it.problem == target.position && it.kind == kind } == 1 } }) { "回执与正文核对来源不一致" }
            }
            require(receipt.sourceId in items && receipt.version >= 1 && receipt.digest.matches(Regex("[a-f0-9]{64}")) &&
                (receipt.responseDigest.isEmpty() || receipt.responseDigest.matches(Regex("[a-f0-9]{64}"))) && receipt.revision >= 1 &&
                receipt.localReason.length <= 300 && receipt.directoryNote.length <= 1000 && (receipt.taskId == null || tasks[receipt.taskId]?.let { it.kind == TaskKind.ORGANIZE && it.itemId == receipt.sourceId } == true)) { "收录版本或任务无效" }
            require(receipt.images.size <= 100 && receipt.images.all { it.mediaId in media && it.effectiveMediaId in media && it.cropVersion >= 0 }) { "回执图片引用无效" }
            require(receipt.directoryScope?.let { scope -> scope.size <= KnowledgeChanges.MAX_NODES && scope.all { (id, version) -> id.matches(Regex("[a-f0-9-]{36}")) && version > 0 } } != false)
            require(receipt.targets.size <= 12 && receipt.targets.map { it.position } == receipt.targets.indices.toList() && receipt.targets.all { target ->
                target.itemId == (if (target.position == 0 && receipt.targets.drop(1).all { it.splitFrom != null }) receipt.sourceId else Dialogues.stable("review-child:${receipt.taskId}:${receipt.sourceId}:${target.position}")) &&
                    (target.printedNumber == null || target.printedNumber.matches(Regex("[0-9]{1,4}"))) && target.uncertainty.length <= 3000 &&
                    target.nodeIds.size <= 40 && target.nodeVersions.keys == target.nodeIds.toSet() && target.nodeVersions.values.all { it >= 1 } && target.nodeIds.all { it.matches(Regex("[a-f0-9-]{36}")) } &&
                    target.linkBindings.all { (kind, refs) -> kind.isLink && refs.size <= 20 && refs.all { (label,id) -> label.length in 1..60 && id in target.nodeIds } } &&
                    target.deniedLinks.all { (kind, refs) -> kind.isLink && refs.size <= 2000 && refs.all { it.length in 1..60 } } &&
                    (target.itemId == receipt.sourceId || items[target.itemId]?.let { receipt.sourceId in it.sourceIds } != false)
            }) { "收录目标超出当次资料范围" }
        }
    }
}

enum class IntakeAction { READ, EDIT, CHECK, SETTINGS, PROGRESS, DIRECTORY }
data class IntakeView(val summary: String, val action: IntakeAction = IntakeAction.READ, val caption: String = "查看资料",
    val receipt: IntakeReceipt? = null, val openIds: List<String> = emptyList(), val attention: Boolean = false, val proposalId: String? = null,
    val revisionAnchor: String? = null)

object IntakeProjector {
    fun title(item: Item, target: IntakeTarget? = null): String {
        val summary = item.title.takeUnless { it.isBlank() || it == "待整理资料" } ?: item.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(56)
        return listOfNotNull(target?.printedNumber?.let { "第${it}题" }, summary?.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank {
            SimpleDateFormat("M月d日", Locale.CHINA).format(Date(item.createdAt)) + if (item.kind == ItemKind.NOTE) "的笔记" else "收录的原始页"
        }
    }
    fun all(s: Snapshot): Map<String, IntakeView> {
        val receipts = s.receipts.associateBy { it.id }; val tasks = s.tasks.associateBy { it.id }; val items = s.items.associateBy { it.id }
        val drafts = s.captures.filter { it.state != CaptureState.CLOSED }.map { it.itemId }.toSet(); val pending = s.pendingImages.groupingBy { it.itemId }.eachCount()
        val children = s.receipts.flatMap { receipt -> receipt.targets.filter { it.itemId != receipt.sourceId && it.body == BodyState.SAVED }.map { it.itemId to receipt } }.toMap()
        val suggestions = s.knowledgeProposals.filter { it.taskId!=null && it.needsDecision }.groupBy { it.taskId }
        val dialogues = s.dialogues.associateBy { it.sourceTaskId to it.itemId }
        return items.mapValues { (id, item) ->
            val receipt = receipts[item.currentIntakeId]; val task = tasks[receipt?.taskId]; val targets = receipt?.targets.orEmpty()
            val remaining = targets.filter { it.body == BodyState.PENDING }; val saved = targets.filter { it.body == BodyState.SAVED && it.mergedInto == null }; val skipped = targets.count { it.body == BodyState.SKIPPED }
            val ids = saved.map { it.itemId }.filter { it in items }; val missing = saved.size - ids.size
            val counts = listOfNotNull("已存 ${ids.size} 道", if (remaining.isNotEmpty()) "${remaining.size} 道待核对" else null, if (skipped > 0) "跳过 $skipped 道" else null, if (missing > 0) "已移除 $missing 道" else null).joinToString("，")
            val local = if (item.kind == ItemKind.NOTE) "笔记已存" else if (!receipt?.images.isNullOrEmpty()) "原图已存" else "资料已存"
            val unsent = if (task?.generation == 0 && !task.possiblySent && task.attempts == 0) "尚未发送，" else ""
            val body = when {
                id in drafts -> IntakeView(if (id in pending) "草稿已保留 · 还有 ${pending[id]} 张图片待处理" else "草稿已保留", IntakeAction.EDIT, "继续这份草稿", receipt, attention = true)
                receipt == null -> IntakeView(if (id in children) "已存子题 · 可查看来源" else "本地资料 · 无本次收录回执")
                receipt.defaultAdoption && targets.isNotEmpty() -> {
                    val distinctSegments = dialogues[receipt.taskId to receipt.sourceId]?.fields.orEmpty().count { field -> field.id in receipt.localSegments &&
                        (field.problemIndex() == null || saved.any { it.position == field.problemIndex() }) }
                    val parts = remaining.size + distinctSegments
                    val summary = if (item.kind == ItemKind.NOTE) "已收 ${ids.size} 份笔记" else "已收 ${ids.size} 道"
                    IntakeView(listOfNotNull(summary, if (parts > 0) "原页有 $parts 处未辨明" else null,
                        if (missing > 0) "已移除 $missing 道" else null, if (skipped > 0) "跳过 $skipped 道" else null).joinToString("，"), receipt = receipt, openIds = ids)
                }
                task?.status in setOf(TaskStatus.FAILED, TaskStatus.STALE, TaskStatus.PAUSED, TaskStatus.CANCELLED) && remaining.isNotEmpty() -> IntakeView("$counts · 旧候选未继续写入", IntakeAction.PROGRESS, "查看处理详情", receipt, ids, true)
                remaining.isNotEmpty() -> IntakeView(if (saved.isEmpty() && skipped == 0) "识别到 ${targets.size} 处，待核对正文" else counts, IntakeAction.CHECK,
                    if (remaining.size == 1) "继续核对${remaining.single().label}" else "核对这页的题", receipt, ids, true)
                targets.isNotEmpty() -> IntakeView(if (targets.size == 1 && saved.size == 1) (if (item.aiFilledText) "正文已整理 · AI 转录" else "正文已保存") else counts, receipt = receipt, openIds = ids)
                task == null -> IntakeView("$local · ${receipt.localReason}", receipt = receipt)
                task.status == TaskStatus.WAITING_CONFIG -> IntakeView("$local · ${unsent}缺整理模型或密钥", IntakeAction.SETTINGS, "配置整理模型", receipt)
                task.status == TaskStatus.WAITING_NETWORK -> IntakeView("$local · ${unsent}等待网络", receipt = receipt)
                task.status == TaskStatus.QUEUED && task.stage == TaskStage.REQUEST -> IntakeView("$local · 已排队", receipt = receipt)
                task.status == TaskStatus.RUNNING && task.stage == TaskStage.REQUEST -> IntakeView("$local · 正在识别", receipt = receipt)
                task.stage == TaskStage.APPLY && task.status in TaskQueue.runnable + TaskStatus.RUNNING -> IntakeView("已收到结果 · 正在本地整理", receipt = receipt)
                else -> IntakeView("$local · ${task.status.displayName()}", IntakeAction.PROGRESS, "查看处理详情", receipt, attention = task.status == TaskStatus.FAILED)
            }
            val suggestion = suggestions[receipt?.taskId]?.firstOrNull()
            val view = if (body.action == IntakeAction.READ && suggestion != null && receipt?.defaultAdoption != true) body.copy(action=IntakeAction.DIRECTORY,caption="查看目录建议",attention=true,proposalId=suggestion.id) else body
            val owner = receipt ?: children[id]
            if (!item.archived && owner?.targets?.isNotEmpty() == true && items[owner.sourceId]?.currentIntakeId == owner.id) view.copy(revisionAnchor = id) else view
        }
    }
}
