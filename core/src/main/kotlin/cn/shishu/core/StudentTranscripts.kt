package cn.shishu.core

internal class TranscriptBatch private constructor(private val snapshot: Snapshot, private val receipt: IntakeReceipt,
    private val dialogue: ReviewDialogue, private val originals: Map<String, ImageSegment>) {
    private val blockedImages = TranscriptFeedback.blockedImages(snapshot, receipt)

    fun current(target: IntakeTarget): Boolean {
        val bound = dialogue.targets.getOrNull(target.position) ?: return false
        val prior = snapshot.items.singleOrNull { it.id == target.itemId }
        return bound.itemId == target.itemId && target.body != BodyState.SKIPPED && bound.version == prior?.inputVersion &&
            (prior == null || !prior.archived && !Captures.blocked(snapshot, prior.id) && bound.digest == TaskQueue.digest(snapshot, prior.id) &&
                (prior.id == receipt.sourceId || prior.sourceIds == listOf(receipt.sourceId) && prior.currentIntakeId == null))
    }

    fun project(base: Item, target: IntakeTarget, fields: List<ReviewField> = dialogue.fields,
        edits: List<ReviewEdit> = dialogue.edits, unresolved: List<String> = dialogue.unresolved, applying: Set<String> = emptySet()): Item {
        if (base.id != target.itemId || !current(target)) return base
        var item = base
        val pending = edits.map { it.change.fieldId }.toSet() + unresolved
        val reviewed = dialogue.applications.flatMap { it.decisions.keys }.toSet() + applying
        for (kind in transcriptKinds) {
            val lane = fields.single { it.problem == target.position && it.kind == kind }
            val previous = item.sourceOf(kind)
            if (lane.applied != ReviewState.PENDING && lane.id in reviewed && (item.autoOwns(kind) || previous == null && item.transcript(kind).isEmpty())) {
                item = item.reviewedTranscript(lane, receipt.id); continue
            }
            if (lane.locked || lane.state in transcriptDenials || lane.applied != ReviewState.PENDING || lane.id in pending ||
                (previous != null || item.transcript(kind).isNotEmpty()) && !item.autoOwns(kind) ||
                previous?.restricted == true && previous.receiptId != receipt.id) continue
            val pieces = mutableListOf<TranscriptPiece>(); val lines = mutableListOf<String>()
            for (image in receipt.images) {
                if ((image.mediaId to kind) in blockedImages) continue
                for (field in fields) {
                    if (field.kind != ReviewKind.SEGMENT) continue
                    val segment = field.value.segment ?: continue
                    if (segment.mediaId != image.mediaId || segment.cropVersion != image.cropVersion || segment.problemIndex != target.position ||
                        segment.text.isBlank() || segment.attribution.isBlank() || field.applied in transcriptDenials) continue
                    val retained = previous?.receiptId == receipt.id && previous.pieces.any { it.fieldId == field.id }
                    if (!retained && (field.id in pending || field.state in transcriptDenials)) continue
                    if (kind == ReviewKind.WORK && (segment.role != MediaRole.WORK || segment.author != ImageAuthor.STUDENT) ||
                        kind == ReviewKind.ANNOTATION && (segment.role != MediaRole.ANNOTATION || segment.author != ImageAuthor.TEACHER)) continue
                    val raw = originals[field.id] ?: continue
                    if (!(field.applied == ReviewState.CORRECT && field.id in reviewed) && (segment.confidence == Confidence.PENDING || raw.confidence != Confidence.SUPPORTED ||
                        raw.author != segment.author || raw.role != segment.role || raw.problemIndex != segment.problemIndex ||
                        raw.attribution.isBlank() || raw.text != segment.text)) continue
                    pieces += TranscriptPiece(field.id, image); lines += segment.text
                }
            }
            val text = lines.joinToString("\n")
            if (text.length > (if (kind == ReviewKind.WORK) 60_000 else 30_000) || pieces.isEmpty() && previous == null) continue
            val restricted = previous?.restricted == true || fields.any { field -> field.kind == ReviewKind.SEGMENT &&
                field.applied != ReviewState.PENDING && (field.value.segment?.problemIndex == target.position || previous?.pieces?.any { it.fieldId == field.id } == true) }
            item = item.withTranscript(kind, text, TranscriptSource(TranscriptOrigin.AUTOMATIC, receipt.id, pieces, transcriptDigest(text), restricted))
        }
        return item
    }

    fun preview(updated: ReviewDialogue, only: String? = null): ReviewDialogue {
        val previews = receipt.targets.filter { (only == null || it.itemId == only) && current(it) }.associate { target ->
            val base = snapshot.items.find { it.id == target.itemId } ?: Item(id = target.itemId)
            target.position to project(base, target, updated.fields, updated.edits, updated.unresolved, updated.applications.lastOrNull()?.decisions?.keys.orEmpty())
        }
        return updated.copy(fields = updated.fields.map { field ->
            val item = previews[field.problem]
            if (item == null || field.kind !in transcriptKinds || field.locked || field.state != ReviewState.PENDING ||
                field.applied != ReviewState.PENDING || updated.edits.any { it.change.fieldId == field.id }) field
            else field.copy(value = ReviewValue(text = item.transcript(field.kind)))
        })
    }

    companion object {
        fun verified(s: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue): TranscriptBatch? {
            if (!receipt.transcriptionAllowed || !s.preferences.autoConsent || !s.preferences.autoAnalysis || receipt.images.isEmpty()) return null
            val task = s.tasks.singleOrNull { it.id == receipt.taskId && it.id == dialogue.sourceTaskId && it.itemId == receipt.sourceId } ?: return null
            val source = s.items.singleOrNull { it.id == receipt.sourceId } ?: return null
            val dispatched = if (task.intakeDispatchStamp.isEmpty()) task.possiblySent && (source.inputVersion > receipt.version || receipt.digest == dialogue.inputDigest)
                else task.intakeDispatchStamp == receipt.dispatchStamp()
            if (!task.automatic || !dispatched || task.kind != TaskKind.ORGANIZE || task.stage !in setOf(TaskStage.APPLY, TaskStage.DONE) ||
                task.status !in setOf(TaskStatus.RUNNING, TaskStatus.NEEDS_CONFIRMATION, TaskStatus.COMPLETED) ||
                receipt.id != source.currentIntakeId || dialogue.itemId != source.id || source.archived || Captures.blocked(s, source.id) ||
                dialogue.invalidReason.isNotBlank() || task.inputVersion != source.inputVersion || task.inputDigest != dialogue.inputDigest ||
                dialogue.inputVersion != source.inputVersion || dialogue.inputDigest != TaskQueue.digest(s, source.id) ||
                receipt.version > source.inputVersion ||
                receipt.images != dialogue.images || receipt.images != runCatching { ImageInputs.sources(s, source.id) }.getOrNull() ||
                receipt.targets.map { it.itemId } != dialogue.targets.map { it.itemId }) return null
            val raw = runCatching { IntakeAnalysis.decode(task.artifact).first }.getOrNull() ?: return null
            if (raw.items.size != receipt.targets.size || raw.segments.any { segment -> receipt.images.none { it.mediaId == segment.mediaId } }) return null
            val firstValues = dialogue.applications.flatMap { it.changes }.asReversed().associate { it.fieldId to it.before.segment }
            val originals = buildMap {
                for (image in receipt.images) {
                    val segments = raw.segments.filter { it.mediaId == image.mediaId }
                    val fields = dialogue.fields.filter { it.kind == ReviewKind.SEGMENT && it.value.segment?.mediaId == image.mediaId }
                    if (fields.size < segments.size) continue
                    fields.zip(segments).forEach { (field, segment) ->
                        val bound = firstValues[field.id] ?: field.value.segment
                        if (bound?.mediaId == image.mediaId && bound.cropVersion == image.cropVersion && bound.text == segment.text &&
                            (segment.cropVersion == 0L || segment.cropVersion == image.cropVersion)) put(field.id, segment)
                    }
                }
            }
            return TranscriptBatch(s, receipt, dialogue, originals)
        }
    }
}
