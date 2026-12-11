package cn.shishu.core

data class ErrorAttribution(val itemId: String, val receiptId: String, val dialogueId: String, val revision: Long,
    val fieldId: String, val eventId: String, val category: ErrorCategory, val knowledge: String, val lineNumber: Int, val line: String,
    val quote: String, val condition: String, val explanation: String, val image: ImageSource?, val origin: ReviewOrigin)

object ErrorAttributions {
    private data class WorkLine(val number: Int, val text: String, val segmentId: String?, val image: ImageSource?, val eligible: Boolean, val relocated: Boolean = false)
    private val nonStudent = Regex("老师|教师|批注|参考解答|参考答案|答案解析|作者不明|归属不明|他人作答|同学的解")
    private val studentHeading = Regex("^\\s*(我的原始作答|我的作答|我的过程|学生原始作答)\\s*[：:]?\\s*$")
    private val clauseBreak = Regex("[，。；：;]")

    private fun conditions(text: String): Set<String> = buildSet {
        text.lineSequence().forEach { line ->
            if (line.isNotBlank()) add(line.trim())
            line.split(clauseBreak).filter { it.isNotBlank() }.forEach { add(it.trim()) }
        }
    }

    fun forItem(snapshot: Snapshot, itemId: String): List<ErrorAttribution> = rows(snapshot, itemId, committed = false)

    internal fun rows(snapshot: Snapshot, itemId: String, committed: Boolean, anchorsOnly: Boolean = false): List<ErrorAttribution> {
        val item = snapshot.items.singleOrNull { it.id == itemId && it.collection == ItemCollection.WRONG && it.kind == ItemKind.QUESTION } ?: return emptyList()
        val receiptId = item.currentIntakeId ?: item.sourceIds.singleOrNull()?.let { parent -> snapshot.items.find { it.id == parent }?.currentIntakeId }
        val receipt = snapshot.receipts.singleOrNull { it.id == receiptId } ?: return emptyList()
        val target = receipt.targets.singleOrNull { it.itemId == itemId && it.body == BodyState.SAVED } ?: return emptyList()
        if (target.uncertainty.isNotBlank() || item.id != receipt.sourceId && target.position != item.sourceProblemIndex) return emptyList()
        val stored = snapshot.dialogues.singleOrNull { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId } ?: return emptyList()
        val dialogue = if (committed) stored.copy(edits = emptyList(), unresolved = emptyList(), fields = stored.fields.map { it.copy(state = it.applied) }) else stored
        val batch = TranscriptBatch.verified(snapshot, receipt, dialogue, forErrors = true) ?: return emptyList()
        if (!batch.current(target)) return emptyList()
        val body = batch.raw.items.getOrNull(target.position) ?: return emptyList()
        if (body.kind == ItemKind.NOTE || body.uncertainty.isNotBlank()) return emptyList()
        val fields = dialogue.fields.associateBy { it.id }
        val bodyField = IntakeBodies.text(dialogue, target.position)
        val lane = dialogue.fields.single { it.kind == ReviewKind.WORK && it.problem == target.position }
        if (!clean(dialogue, lane) || !clean(dialogue, bodyField) || item.work.isBlank() ||
            dialogue.applications.any { app -> app.changes.any { it.fieldId == bodyField.id && it.before != it.after } }) return emptyList()
        val task = snapshot.tasks.single { it.id == receipt.taskId }
        val lines = if (item.autoOwns(ReviewKind.WORK)) {
            val source = requireNotNull(item.workSource)
            if (source.receiptId != receipt.id) return emptyList()
            val images = runCatching { ImageInputs.sources(snapshot, itemId) }.getOrNull() ?: return emptyList()
            val text = ArrayList<String>(); val parts = ArrayList<WorkLine>()
            for (piece in source.pieces) {
                val field = fields[piece.fieldId] ?: return emptyList(); val segment = field.value.segment ?: return emptyList()
                val relocated = batch.relocatedStudentPiece(field, target.position, piece.image)
                val valid = piece.image in images && (batch.originalStudentPiece(field, target.position, piece.image) || relocated)
                text += segment.text
                segment.text.lines().forEach { parts += WorkLine(parts.size + 1, it, batch.originalSegmentId(field), piece.image, valid, relocated) }
            }
            if (text.joinToString("\n") != item.work) return emptyList()
            parts
        } else {
            if (!item.isStudentInput() || item.id != receipt.sourceId || receipt.targets.size != 1 || lane.value.text != item.work ||
                dialogue.applications.any { lane.id in it.decisions } || task.dispatchedWorkDigest != receipt.workStamp(item.work) &&
                !(task.dispatchedWorkDigest.isEmpty() && item.inputVersion == receipt.version && receipt.digest == task.inputDigest)) return emptyList()
            var student = true
            item.work.lines().mapIndexed { index, text ->
                if (nonStudent.containsMatchIn(text)) student = false else if (studentHeading.matches(text)) student = true
                WorkLine(index + 1, text, null, null, student)
            }
        }
        val history = dialogue.applications.flatMap { it.changes }.asReversed().associate { it.fieldId to it.before }
        val bodyLines = conditions(body.text).intersect(conditions(item.text))
        val segments = lines.filter { it.eligible }.mapNotNull { it.segmentId }.toSet()
        val candidates = batch.raw.errors.mapIndexedNotNull { index, original ->
            val position = original.problemIndex ?: if (receipt.targets.size == 1) 0 else null
            if (position != target.position || original.confidence != Confidence.SUPPORTED || original.source !in setOf(QuoteSource.STUDENT_WORK, QuoteSource.EXTRACTED_WORK)) return@mapIndexedNotNull null
            val field = fields[Dialogues.stable("review:${task.id}:${receipt.sourceId}:error:$index")] ?: return@mapIndexedNotNull null
            val error = if (anchorsOnly) original.copy(problemIndex = position) else field.value.error ?: return@mapIndexedNotNull null
            if ((history[field.id] ?: field.value).error != original.copy(problemIndex = position) || error.problemIndex != position ||
                field.kind != ReviewKind.ERROR || error.source != original.source || field.eventId == null || field.eventId != Dialogues.stable("analysis:${task.id}:$itemId:$index") || !anchorsOnly && (!clean(dialogue, field) ||
                    field.eventId in snapshot.preferences.suppressedEventIds || snapshot.events.any { it.id == field.eventId && (it.excluded || it.origin != EvidenceOrigin.AI_INFERENCE) })) return@mapIndexedNotNull null
            val line = lines.singleOrNull { error.quote in it.text } ?: return@mapIndexedNotNull null
            if (line.relocated && (line.segmentId !in original.segmentIds || original.conditionQuote.isBlank() || original.conditionQuote !in bodyLines)) return@mapIndexedNotNull null
            if (!line.eligible || line.text.indexOf(error.quote) != line.text.lastIndexOf(error.quote) || (line.image != null) != (error.source == QuoteSource.EXTRACTED_WORK) ||
                error.segmentIds.isNotEmpty() && (line.segmentId !in error.segmentIds || !segments.containsAll(error.segmentIds))) return@mapIndexedNotNull null
            if (ErrorChecks.isTrial(line.text, lines.getOrNull(line.number - 2)?.takeIf { it.eligible }?.text, lines.getOrNull(line.number)?.takeIf { it.eligible }?.text)) return@mapIndexedNotNull null
            val condition = original.conditionQuote.ifBlank {
                val cited = (bodyLines.asSequence() + lines.asSequence().take(line.number - 1).filter { it.eligible }.map { it.text.trim() })
                    .filter { it.length in 2..2000 && it != line.text.trim() && it in original.explanation }.distinct().take(2).toList()
                if (cited.size > 1) return@mapIndexedNotNull null
                cited.singleOrNull() ?: body.text.trim()
            }
            if (condition.isBlank() || condition.length > 2000 || condition.trim() !in bodyLines &&
                lines.none { it.eligible && it.number < line.number && it.text.trim() == condition.trim() }) return@mapIndexedNotNull null
            if (error.quote != original.quote || error.segmentIds != original.segmentIds || error.conditionQuote != original.conditionQuote) return@mapIndexedNotNull null
            val checked = ErrorChecks.explanation(original, line.text, condition, item.text) ?: return@mapIndexedNotNull null
            val explanation = if (field.applied == ReviewState.CORRECT && field.origin == ReviewOrigin.USER_PROVIDED) error.explanation else checked
            ErrorAttribution(item.id, receipt.id, dialogue.id, dialogue.revision, field.id, field.eventId, error.category, error.knowledge,
                line.number, line.text, error.quote, condition, explanation, line.image, field.origin).takeIf {
                    anchorsOnly || !ErrorFeedback.held(snapshot, receipt, item, dialogue, it)
                }
        }
        return if (anchorsOnly) candidates else candidates.groupBy { it.lineNumber }.toSortedMap().values.map { group ->
            group.firstOrNull { it.origin == ReviewOrigin.USER_PROVIDED } ?: group.firstOrNull { it.origin == ReviewOrigin.USER_REVIEWED_AI } ?: group.first()
        }
    }

    private fun clean(dialogue: ReviewDialogue, field: ReviewField) = field.state !in transcriptDenials && field.applied !in transcriptDenials &&
        field.id !in dialogue.unresolved && dialogue.edits.none { it.change.fieldId == field.id }
}
