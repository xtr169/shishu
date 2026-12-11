package cn.shishu.core

object AutomaticMethods {
    internal fun bodyKey(part: OrganizedItem) = transcriptDigest(part.text.filterNot(Char::isWhitespace))
    internal fun questionKeys(s: Snapshot, receipt: IntakeReceipt, items: List<OrganizedItem>): List<String?> {
        val previous = s.receipts.filter { it.sourceId == receipt.sourceId && it.methodSitting == receipt.methodSitting && it.version < receipt.version && it.targets.isNotEmpty() }
            .maxByOrNull { it.version }
        val bodies = items.map(::bodyKey)
        val keys = items.mapIndexed { index, part ->
            val number = part.printedNumber; val uniqueNumber = number != null && items.count { it.printedNumber == number } == 1
            val body = bodies[index]
            if (previous == null) when {
                items.size == 1 -> ""
                uniqueNumber -> transcriptDigest("number:$number")
                bodies.count { it == body } == 1 -> body
                else -> null
            } else {
                val byBody = previous.targets.singleOrNull { it.methodBodyKey == body }
                val byNumber = if (uniqueNumber) previous.targets.singleOrNull { it.printedNumber == number } else null
                when {
                    byBody != null && byNumber != null && byBody != byNumber -> null
                    byBody != null && number != null && byBody.printedNumber != null && number != byBody.printedNumber -> null
                    byNumber != null || byBody != null -> (byNumber ?: byBody)?.methodQuestionKey
                    items.size == 1 && previous.targets.size == 1 && number == previous.targets.single().printedNumber -> previous.targets.single().methodQuestionKey
                    else -> null
                }
            }
        }
        return keys.map { key -> key?.takeIf { keys.count { it == key } == 1 } }
    }

    internal fun suppression(id: String, sourceMethod: String) = Dialogues.stable("method-row:$id:$sourceMethod")
    internal fun held(s: Snapshot, id: String, method: String) = suppression(id, method) in s.preferences.suppressedEventIds

    fun currentSitting(s: Snapshot, itemId: String): String? {
        if (!MethodObservationInput.enabled(s) || Captures.blocked(s, itemId)) return null
        val item = s.item(itemId)
        val receiptId = item.currentIntakeId ?: item.sourceIds.singleOrNull()?.let { source -> s.items.singleOrNull { it.id == source }?.currentIntakeId }
        val receipt = s.receipts.singleOrNull { it.id == receiptId } ?: return null
        val task = s.tasks.singleOrNull { it.id == receipt.taskId && MethodObservationInput.allowed(s, it) } ?: return null
        if (task.status == TaskStatus.STALE || !TaskQueue.validInput(s, task)) return null
        return methodSitting(s, item)?.id
    }

    internal fun afterHintChange(before: Snapshot, next: Snapshot): Snapshot {
        if (!MethodObservationInput.enabled(next) || before.events === next.events && before.preferences.suppressedEventIds == next.preferences.suppressedEventIds) return next
        fun hints(s: Snapshot) = s.events.filter { it.methodSittingId != null && !it.excluded && it.id !in s.preferences.suppressedEventIds && it.hintLevel > 0 }.associateBy { it.id }
        val prior = hints(before); val after = hints(next)
        val changed = (prior.keys + after.keys).filter { prior[it] != after[it] }.mapNotNull { (after[it] ?: prior[it])?.methodSittingId }.toSet()
        if (changed.isEmpty()) return next
        return next.receipts.filter { receipt -> receipt.targets.any { it.body == BodyState.SAVED && receipt.sittingFor(it)?.id in changed } }
            .fold(next) { snapshot, receipt -> reconcile(snapshot, receipt.id) }
    }

    internal fun reconcile(s: Snapshot, receiptId: String, onlyExistingFor: Set<String>? = null, revisedSegments: Set<String> = emptySet()): Snapshot {
        val receipt = s.receipts.singleOrNull { it.id == receiptId } ?: return s
        val rows = MethodEvidence.rows(s, receipt); if (rows.isEmpty()) return s
        val dialogue = s.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
        val reviewedIds = dialogue.applications.flatMap { app -> app.results.filterValues { it.disposition == ReviewDisposition.WRITTEN }.keys }.toSet()
        val reviewed = dialogue.fields.filter { it.id in reviewedIds && (it.kind.isLink || it.kind in setOf(ReviewKind.TEXT, ReviewKind.TITLE, ReviewKind.WORK, ReviewKind.SEGMENT)) }.mapNotNull { it.problemIndex() }.toSet()
        val attempts = s.methodAttempts.associateBy { it.id }.toMutableMap(); var changed = false
        for (target in receipt.targets) {
            if (onlyExistingFor != null && target.itemId !in onlyExistingFor) continue
            val existingOnly = onlyExistingFor != null || target.position in reviewed
            val sitting = receipt.sittingFor(target) ?: continue
            val id = sitting.id; val old = attempts[id]; val item = s.items.find { it.id == target.itemId } ?: continue
            if (existingOnly && old == null) continue
            if (id in s.preferences.suppressedEventIds || old?.excluded == true || old != null && (old.performances.none { it.source != null } ||
                    old.sampleKey != sitting.sampleKey || old.time != sitting.time || old.history.size >= 100)) continue
            val fresh = rows[item.id].orEmpty().filterNot { suppression(id, it.methodId) in s.preferences.suppressedEventIds }
                .filter { !existingOnly || old?.performances.orEmpty().any { prior -> prior.source?.methodId == it.methodId } || old != null && it.source?.fieldId in revisedSegments }
            if (fresh.isEmpty()) continue
            val performances = if (old?.manualOverride != true) fresh else old.performances.map { prior ->
                val current = fresh.singleOrNull { it.methodId == prior.source?.methodId }
                when {
                    current == null -> prior
                    !prior.confirmed && prior.source?.methodId !in old.lockedRows -> current
                    current.evidence == prior.evidence -> prior.copy(source = current.source)
                    else -> prior
                }
            }
            if (old != null && old.itemId == item.id && old.performances == performances) continue
            attempts[id] = if (old == null) MethodAttempt(id, item.id, item.inputVersion, sitting.time, sitting.sampleKey,
                performances = performances, origin = EvidenceOrigin.AI_INFERENCE)
            else old.copy(itemId = item.id, inputVersion = item.inputVersion, performances = performances, revision = old.revision + 1,
                history = old.history + AttemptRevision(old.revision, now(), "依本次已保存的学生原文重验来源", old.performances))
            changed = true
        }
        return if (!changed) s else s.copy(methodAttempts = attempts.values.toList(), messages = Learning.invalidateSummaries(s), dialogues = s.dialogues.map { dialogue ->
            if (dialogue.invalidReason.isBlank() && dialogue.fields.any { field -> attempts[field.attemptId]?.let { it.itemId != dialogue.itemId } == true })
                dialogue.copy(invalidReason = "同次作答已重新绑定原题，请从当前题目核对", revision = dialogue.revision + 1) else dialogue })
    }

    fun visible(s: Snapshot, itemId: String? = null): List<MethodAttempt> {
        if (!s.preferences.memoryEnabled) return emptyList()
        val cache = mutableMapOf<String, Map<String, List<MethodPerformance>>>()
        val receipts by lazy { s.receipts.associateBy { it.id } }
        val items by lazy { s.items.associateBy { it.id } }; val analyses by lazy { s.analyses.associateBy { it.id } }
        return s.methodAttempts.mapNotNull { attempt ->
            if (itemId != null && attempt.itemId != itemId || attempt.excluded || attempt.id in s.preferences.suppressedEventIds) return@mapNotNull null
            val item = items[attempt.itemId] ?: return@mapNotNull null
            if (item.archived || item.kind != ItemKind.QUESTION || attempt.analysisId != null && analyses[attempt.analysisId]?.let {
                it.inputVersion == item.inputVersion && it.confidence != Confidence.PENDING && it.sourceCurrent(s) } != true) return@mapNotNull null
            if (attempt.performances.none { it.source != null }) return@mapNotNull attempt.takeUnless {
                it.origin == EvidenceOrigin.AI_INFERENCE && it.analysisId == null && !it.manualOverride }
            val rows = attempt.performances.filter { row ->
                val ref = row.source ?: return@filter attempt.manualOverride && row.confirmed
                val receipt = receipts[ref.receiptId] ?: return@filter false
                val target = receipt.targets.singleOrNull { it.itemId == attempt.itemId } ?: return@filter false
                val sitting = receipt.sittingFor(target) ?: return@filter false
                if (sitting.id != attempt.id || sitting.time != attempt.time || sitting.sampleKey != attempt.sampleKey ||
                    suppression(attempt.id, ref.methodId) in s.preferences.suppressedEventIds) return@filter false
                val current = cache.getOrPut(receipt.id) { MethodEvidence.rows(s, receipt) }[attempt.itemId].orEmpty().singleOrNull { it.source == ref }
                current != null && (row == current || (row.confirmed || ref.methodId in attempt.lockedRows) && attempt.manualOverride && row.evidence == current.evidence && s.knowledgePoints.any { it.id == row.methodId && it.scorable })
            }
            if (rows.isEmpty()) null else {
                val refs = rows.mapNotNull { it.source }.toSet()
                attempt.copy(performances = rows, history = attempt.history.mapNotNull { revision ->
                    val valid = revision.before.filter { it.source in refs }; if (valid.isEmpty()) null else revision.copy(before = valid) })
            }
        }
    }

    private fun checked(s: Snapshot, id: String, revision: Int, originalMethod: String): Pair<MethodAttempt, MethodPerformance> {
        val attempt = s.methodAttempts.single { it.id == id }
        require(attempt.revision == revision && attempt.history.size < 100) { "作答记录已变化，请重新核对" }
        val row = visible(s, attempt.itemId).singleOrNull { it.id == id }?.performances?.singleOrNull { it.source?.methodId == originalMethod }
        return attempt to requireNotNull(row) { "原文、方法或授权已变化，未改动记录" }
    }

    fun correct(s: Snapshot, id: String, revision: Int, originalMethod: String, method: String, outcome: MethodOutcome, assistance: Assistance): Snapshot {
        val (attempt, row) = checked(s, id, revision, originalMethod)
        require(s.knowledgePoints.any { it.id == method && it.scorable }) { "请选择活动的具体方法" }
        return MethodLearning.revise(s, id, attempt.performances.map { if (it != row) it else it.copy(methodId = method, outcome = outcome,
            assistance = assistance, confirmed = true) }, "学生确认或纠正此行方法表现")
    }

    fun reject(s: Snapshot, id: String, revision: Int, originalMethod: String): Snapshot {
        val key = suppression(id, originalMethod); if (key in s.preferences.suppressedEventIds) return s
        val (attempt, row) = checked(s, id, revision, originalMethod)
        val next = if (attempt.performances.size == 1) MethodLearning.exclude(s, id) else MethodLearning.revise(s, id, attempt.performances - row, "学生否定这条方法观察")
        return next.copy(preferences = next.preferences.copy(suppressedEventIds = next.preferences.suppressedEventIds + key))
    }

    internal fun restore(incoming: Snapshot, current: Snapshot): Snapshot {
        val prior = current.methodAttempts.associateBy { it.id }
        val attempts = incoming.methodAttempts.map { attempt -> prior[attempt.id]?.takeIf { it.manualOverride || it.excluded ||
            it.origin != EvidenceOrigin.AI_INFERENCE && attempt.performances.any { row -> row.source != null } } ?: attempt }
        return MethodObservationInput.revoke(current, incoming.copy(methodAttempts = attempts, preferences = incoming.preferences.copy(
            memoryEnabled = incoming.preferences.memoryEnabled && current.preferences.memoryEnabled,
            autoMethodEvidence = incoming.preferences.autoMethodEvidence && current.preferences.autoMethodEvidence)))
    }

    internal fun invalidateSummaries(before: Snapshot, next: Snapshot): Snapshot {
        if (next.messages.none { it.task == TaskKind.SUMMARY } && next.tasks.none { it.kind == TaskKind.SUMMARY && it.status !in TaskQueue.terminal }) return next
        if (before.methodAttempts.none { attempt -> attempt.performances.any { it.source != null } } && next.methodAttempts.none { attempt -> attempt.performances.any { it.source != null } }) return next
        if (visible(before) == visible(next)) return next
        return next.copy(messages = Learning.invalidateSummaries(next), tasks = next.tasks.map { if (it.kind == TaskKind.SUMMARY && it.status !in TaskQueue.terminal)
            it.copy(status = TaskStatus.STALE, lease = "", error = "方法表现来源已变更，旧总结失效") else it })
    }
}
