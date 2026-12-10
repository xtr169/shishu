package cn.shishu.core

import kotlinx.serialization.Serializable

@Serializable data class ErrorLineHold(val itemLine: String, val pageLine: String, val receiptId: String, val fieldId: String, val operationId: String?)

object ErrorFeedback {
    private fun hold(receipt: IntakeReceipt, item: Item, row: ErrorAttribution, operation: String?): ErrorLineHold {
        val source = "${row.image?.mediaId ?: "typed"}\u0000${row.line.filterNot(Char::isWhitespace)}"
        return ErrorLineHold(transcriptDigest("${item.id}\u0000$source"), transcriptDigest("${receipt.sourceId}\u0000${item.text.filterNot(Char::isWhitespace)}\u0000$source"),
            receipt.id, row.fieldId, operation)
    }

    internal fun held(snapshot: Snapshot, receipt: IntakeReceipt, item: Item, dialogue: ReviewDialogue, row: ErrorAttribution): Boolean {
        val key = hold(receipt, item, row, null)
        val guards = snapshot.preferences.errorLineHolds.filter { it.itemLine == key.itemLine || it.receiptId != receipt.id && it.pageLine == key.pageLine }
        if (guards.isNotEmpty()) return guards.any { guard -> guard.receiptId != receipt.id || guard.fieldId != row.fieldId || guard.operationId == null ||
            dialogue.applications.singleOrNull { it.id == guard.operationId }?.changes?.singleOrNull { it.fieldId == row.fieldId }?.after != dialogue.fields.single { it.id == row.fieldId }.value }
        val priorDecision = snapshot.dialogues.any { prior -> (prior.itemId == receipt.sourceId || prior.targets.any { it.itemId == item.id }) && prior.fields.any fieldCheck@{ field ->
            if (field.id == row.fieldId) return@fieldCheck false
            val error = field.value.error ?: return@fieldCheck false
            val position = error.problemIndex ?: return@fieldCheck false
            val sameItem = prior.targets.getOrNull(position)?.itemId == item.id
            val samePage = prior.id != dialogue.id && prior.itemId == receipt.sourceId && prior.fields.any { it.problem == position && it.kind == ReviewKind.TEXT && it.value.text == item.text }
            (sameItem || samePage) && (field.applied in transcriptDenials || field.eventId in snapshot.preferences.suppressedEventIds ||
                snapshot.events.any { it.id == field.eventId && (it.excluded || it.origin == EvidenceOrigin.USER_CORRECTION) } ||
                prior.applications.any { app -> app.changes.any { it.fieldId == field.id && it.before != it.after } }) &&
                (listOf(error.quote) + prior.applications.flatMap { app -> app.changes.filter { it.fieldId == field.id }.mapNotNull { it.before.error?.quote } }).any {
                    it == row.quote || it.trim() == row.line.trim() } &&
                (row.image == null && error.source == QuoteSource.STUDENT_WORK || row.image != null && error.source == QuoteSource.EXTRACTED_WORK &&
                    prior.images.any { it.mediaId == row.image.mediaId })
        } }
        if (priorDecision) return true
        return snapshot.analyses.any { prior ->
            if (prior.itemId != item.id || prior.taskId == receipt.taskId || prior.dialogueId != null) return@any false
            val candidates = if (!prior.userEdited) prior.errors else {
                val task = snapshot.tasks.find { it.id == prior.taskId } ?: return@any true
                val raw = runCatching { AnalysisPipeline.parse(task.artifact) }.getOrNull() ?: return@any true
                raw.errors.filter { raw.items.size == 1 || it.problemIndex == item.sourceProblemIndex }
            }
            candidates.withIndex().any { (index, error) ->
                val event = prior.errorEventIds.getOrNull(index) ?: Dialogues.stable("analysis:${prior.taskId}:${item.id}:$index")
                (error.quote == row.quote || error.quote.trim() == row.line.trim()) && (prior.userEdited || event in snapshot.preferences.suppressedEventIds ||
                    snapshot.events.any { it.id == event && (it.excluded || it.origin == EvidenceOrigin.USER_CORRECTION) })
            }
        }
    }

    internal fun remember(snapshot: Snapshot, rows: List<ErrorAttribution>, operation: String?): Snapshot {
        if (rows.isEmpty()) return snapshot
        val added = rows.map { row -> hold(snapshot.receipts.single { it.id == row.receiptId }, snapshot.item(row.itemId), row, operation) }
        return snapshot.copy(preferences = snapshot.preferences.copy(errorLineHolds = (added + snapshot.preferences.errorLineHolds).distinctBy { it.itemLine }))
    }

    internal fun preserveExclusions(before: Snapshot, after: Snapshot): Snapshot {
        if (before.preferences.suppressedEventIds == after.preferences.suppressedEventIds && before.events == after.events) return after
        val ids = (after.preferences.suppressedEventIds - before.preferences.suppressedEventIds).toMutableSet()
        val inferred = before.events.filter { it.origin == EvidenceOrigin.AI_INFERENCE }.map { it.id }.toSet()
        after.events.filter { it.origin == EvidenceOrigin.USER_CORRECTION && it.id in inferred }.forEach { ids += it.id }
        if (ids.isEmpty()) return after
        val items = before.dialogues.flatMap { dialogue -> dialogue.fields.filter { it.eventId in ids }.mapNotNull { field ->
            field.value.error?.problemIndex?.let { dialogue.targets.getOrNull(it)?.itemId }
        } }.distinct()
        val rows = items.flatMap { ErrorAttributions.rows(before, it, committed = true, anchorsOnly = true) }.filter { row -> row.eventId in ids &&
            after.preferences.errorLineHolds.none { it.fieldId == row.fieldId && it !in before.preferences.errorLineHolds } }
        return remember(after, rows.filter { row -> after.items.any { it.id == row.itemId } && after.receipts.any { it.id == row.receiptId } }, null)
    }

    internal fun restore(incoming: Snapshot, current: Snapshot): Snapshot {
        val local = current.preferences.errorLineHolds
        val holds = (local + incoming.preferences.errorLineHolds).distinctBy { it.itemLine }
        val receipts = current.receipts.associateBy { it.id }; val localDialogues = current.dialogues.associateBy { it.sourceTaskId to it.itemId }
        val dialogues = incoming.dialogues.map { saved ->
            val prior = localDialogues[saved.sourceTaskId to saved.itemId] ?: return@map saved
            val receipt = incoming.receipts.singleOrNull { it.taskId == saved.sourceTaskId } ?: return@map saved
            if (receipt.responseDigest.isEmpty() || receipt.responseDigest != receipts[receipt.id]?.responseDigest) return@map saved
            val protected = local.filter { it.receiptId == receipt.id && it.operationId != null }.map { it.fieldId }.toSet()
            if (protected.isEmpty()) return@map saved
            val fields = saved.fields.map { field -> if (field.id !in protected) field else prior.fields.single { it.id == field.id }.copy(
                evidenceAllowed = false, legacyActive = false) }
            val history = prior.applications.mapNotNull { app ->
                val changes = app.changes.filter { it.fieldId in protected }
                if (changes.isEmpty()) null else if (changes.size == app.changes.size) app else {
                    val intent = app.intent.ifEmpty { app.decisions }
                    app.copy(changes = changes, intent = intent, results = intent.mapValues { (id, _) ->
                        if (id in protected && id in app.decisions) app.results[id] ?: ReviewResult(ReviewDisposition.RECORDED, "保留本机人工错因记录，无旧版写入明细")
                        else ReviewResult(ReviewDisposition.BLOCKED, "恢复时仅保留明确保护的错因；未重做此项")
                    }, origins = app.origins.filterKeys(protected::contains), decisions = app.decisions.filterKeys(protected::contains))
                }
            }
            val known = saved.applications.map { it.id }.toSet()
            saved.copy(fields = fields, applications = saved.applications + history.filterNot { it.id in known }, revision = maxOf(saved.revision, prior.revision),
                edits = saved.edits.filterNot { it.change.fieldId in protected }, unresolved = saved.unresolved.filterNot(protected::contains))
        }
        val intakeTasks = current.receipts.mapNotNull { it.taskId }.toSet()
        val localEvents = current.dialogues.filter { it.sourceTaskId in intakeTasks }
            .flatMap { it.fields }.mapNotNull { it.eventId }.toSet()
        val items = incoming.items.map { it.id }.toSet(); val topics = incoming.knowledgePoints.map { it.id }.toSet()
        val manual = current.events.filter { it.id in localEvents && it.itemId in items && it.origin == EvidenceOrigin.USER_CORRECTION && it.analysisId == null }
            .associateBy { it.id }.mapValues { (_, event) ->
                require(topics.containsAll(event.topicIds)) { "旧备份缺少本机手工修订事件的知识来源，未覆盖当前资料" }
                if (event.id in incoming.preferences.suppressedEventIds) event.copy(excluded = true) else event
            }
        val events = incoming.events.map { manual[it.id] ?: it } + manual.values.filter { event -> incoming.events.none { it.id == event.id } }
        val changed = manual.keys.filter { id -> incoming.events.singleOrNull { it.id == id } != manual[id] }.toSet()
        return incoming.copy(dialogues = dialogues, events = events, memories = incoming.memories.filterNot { it.eventIds.any(changed::contains) },
            messages = if (changed.isEmpty()) incoming.messages else Learning.invalidateSummaries(incoming), preferences = incoming.preferences.copy(errorLineHolds = holds))
    }

    fun revise(snapshot: Snapshot, row: ErrorAttribution, category: ErrorCategory, explanation: String, operationId: String) =
        decide(snapshot, row, category, explanation, operationId)
    fun reject(snapshot: Snapshot, row: ErrorAttribution, operationId: String) = decide(snapshot, row, row.category, null, operationId)

    private fun decide(snapshot: Snapshot, row: ErrorAttribution, category: ErrorCategory, explanation: String?, operationId: String): Snapshot {
        require(explanation == null || explanation.isNotBlank() && explanation.length <= 2000) { "修订说明需为 1–2000 字" }
        val dialogue = Dialogues.get(snapshot, row.dialogueId)
        val state = if (explanation == null) ReviewState.REJECTED else ReviewState.CORRECT
        val reason = if (explanation == null) "题内标为不成立" else "题内修订错因"
        dialogue.applications.find { it.id == operationId }?.let { previous ->
            val change = previous.changes.singleOrNull()
            require(previous.revision == row.revision && previous.decisions == mapOf(row.fieldId to state) && change?.reason == reason &&
                (explanation == null || change.after.error?.explanation == explanation && change.after.error.category == category)) { "操作标识已用于另一项修订" }
            return snapshot
        }
        require(row in ErrorAttributions.forItem(snapshot, row.itemId)) { "这条错因或作答来源已改变，请按当前内容重新核对" }
        if (explanation == row.explanation && category == row.category) return snapshot
        val field = dialogue.fields.single { it.id == row.fieldId }
        val value = if (explanation == null) field.value else ReviewValue(error = requireNotNull(field.value.error).copy(category = category, explanation = explanation))
        val prepared = dialogue.copy(fields = dialogue.fields.map { if (it == field) it.copy(state = state, locked = false) else it },
            edits = dialogue.edits + ReviewEdit(ReviewChange(field.id, field.value, value, reason), userProvided = explanation != null))
        return Dialogues.applyDecisions(snapshot, prepared, operationId, row.revision, setOf(field.id), row)
    }

    internal fun finishLocal(snapshot: Snapshot, dialogue: ReviewDialogue, field: ReviewField, app: ReviewApplication, row: ErrorAttribution): Snapshot {
        val target = dialogue.targets.single { it.itemId == row.itemId }
        val updated = dialogue.copy(revision = dialogue.revision + 1, fields = dialogue.fields.map { if (it.id == field.id) field else it },
            edits = dialogue.edits.filterNot { it.change.fieldId == field.id }, applications = dialogue.applications + app)
        var next = Dialogues.put(snapshot, updated)
        next = remember(next, listOf(row), app.id)
        next = next.copy(analyses = next.analyses.map { analysis ->
            val index = analysis.errorEventIds.indexOf(row.eventId)
            if (analysis.id != target.analysisId || index < 0) analysis else if (field.applied == ReviewState.REJECTED) analysis.copy(
                errorEventIds = analysis.errorEventIds.filterNot { it == row.eventId }, errors = analysis.errors.filterIndexed { at, _ -> at != index })
            else analysis.copy(errors = analysis.errors.mapIndexed { at, old -> if (at == index) old.copy(category = field.value.error!!.category, explanation = field.value.error.explanation) else old })
        })
        return ErrorEvidence.afterReview(next, updated, setOf(row.fieldId), allowNew = false, targetIds = setOf(row.itemId))
    }
}
