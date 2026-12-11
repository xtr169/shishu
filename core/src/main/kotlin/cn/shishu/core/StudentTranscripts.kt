package cn.shishu.core

internal class TranscriptBatch private constructor(private val snapshot: Snapshot, private val receipt: IntakeReceipt,
    private val dialogue: ReviewDialogue, val raw: AnalysisProposal, private val originals: Map<String, ImageSegment>) {
    private val blockedImages = TranscriptFeedback.blockedImages(snapshot, receipt)

    fun originalSegmentId(field: ReviewField) = field.value.segment?.id?.takeIf { originals[field.id]?.id == it }

    fun originalStudentPiece(field: ReviewField, position: Int, image: ImageSource) = originals[field.id]?.problemIndex == position && studentSource(field, position, image)

    fun relocatedStudentPiece(field: ReviewField, position: Int, image: ImageSource): Boolean {
        if (originals[field.id]?.problemIndex == position || field.applied != ReviewState.CORRECT || field.origin != ReviewOrigin.USER_PROVIDED || !studentSource(field, position, image)) return false
        val edit = dialogue.applications.lastOrNull { field.id in it.decisions } ?: return false
        return receipt.revisions.any { it.id == edit.id && it.kind == IntakeEditKind.FIELD } && edit.changes.any {
            it.fieldId == field.id && it.after == field.value && it.before.segment?.problemIndex != position && it.before.segment?.belongsTo(ReviewKind.WORK) == true }
    }

    private fun studentSource(field: ReviewField, position: Int, image: ImageSource): Boolean {
        val segment = field.value.segment ?: return false
        val original = originals[field.id] ?: return false
        return (image.mediaId to ReviewKind.WORK) !in blockedImages && field.state !in transcriptDenials && field.applied !in transcriptDenials &&
            field.id !in dialogue.unresolved && dialogue.edits.none { it.change.fieldId == field.id } && image in receipt.images &&
            segment.mediaId == image.mediaId && segment.cropVersion == image.cropVersion && segment.problemIndex == position &&
            original.text == segment.text && original.belongsTo(ReviewKind.WORK) && segment.belongsTo(ReviewKind.WORK) &&
            original.hasTranscriptBasis() && segment.hasTranscriptBasis() && original.confidence == Confidence.SUPPORTED && segment.confidence != Confidence.PENDING
    }

    fun current(target: IntakeTarget): Boolean {
        val bound = dialogue.targets.getOrNull(target.position) ?: return false
        val prior = snapshot.items.singleOrNull { it.id == target.itemId }
        return bound.itemId == target.itemId && target.body != BodyState.SKIPPED && target.mergedInto == null && bound.version == prior?.inputVersion &&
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
                previous != null && previous.receiptId != receipt.id && (previous.restricted || previous.pieces.any { (it.image.mediaId to kind) in blockedImages })) continue
            val pieces = mutableListOf<TranscriptPiece>(); val lines = mutableListOf<String>()
            for (image in receipt.images) {
                for (field in fields) {
                    if (field.kind != ReviewKind.SEGMENT) continue
                    val segment = field.value.segment ?: continue
                    if (segment.mediaId != image.mediaId || segment.cropVersion != image.cropVersion || segment.problemIndex != target.position ||
                        segment.text.isBlank() || !segment.hasTranscriptBasis() || field.applied in transcriptDenials) continue
                    val retained = previous?.receiptId == receipt.id && previous.pieces.any { it.fieldId == field.id }
                    if (!retained && (field.id in pending || field.state in transcriptDenials)) continue
                    val acknowledged = field.applied == ReviewState.CORRECT && field.id in reviewed
                    if (!acknowledged && (image.mediaId to kind) in blockedImages) continue
                    if (!segment.belongsTo(kind)) continue
                    val raw = originals[field.id] ?: continue
                    val uncertain = raw.confidence == Confidence.PENDING && segment.confidence == Confidence.PENDING && raw.legible && segment.legible && !field.locked
                    if (!acknowledged && ((!uncertain && (segment.confidence == Confidence.PENDING || raw.confidence != Confidence.SUPPORTED)) ||
                        raw.author != segment.author || raw.role != segment.role || raw.problemIndex != segment.problemIndex ||
                        !raw.hasTranscriptBasis() || raw.text != segment.text)) continue
                    pieces += TranscriptPiece(field.id, image, uncertain && !acknowledged); lines += segment.text
                }
            }
            val text = lines.joinToString("\n")
            if (text.length > (if (kind == ReviewKind.WORK) 60_000 else 30_000) || pieces.isEmpty() && previous == null) continue
            val ownIds = (pieces + previous?.takeIf { it.receiptId == receipt.id }?.pieces.orEmpty()).map { it.fieldId }.toSet()
            val restricted = previous?.restricted == true || fields.any { it.id in ownIds && it.applied != ReviewState.PENDING }
            val source = if (pieces.isEmpty() && !restricted) null else TranscriptSource(TranscriptOrigin.AUTOMATIC, receipt.id, pieces, transcriptDigest(text), restricted)
            item = item.withTranscript(kind, text, source)
        }
        return item
    }

    fun preview(updated: ReviewDialogue, only: String? = null, affected: Set<String>? = null): ReviewDialogue {
        val previews = receipt.targets.filter { (only == null || it.itemId == only) && (affected == null || it.itemId in affected) && current(it) }.associate { target ->
            val base = snapshot.items.find { it.id == target.itemId } ?: Item(id = target.itemId)
            target.position to project(base, target, updated.fields, updated.edits, updated.unresolved, updated.applications.lastOrNull()?.decisions?.keys.orEmpty())
        }
        return updated.copy(fields = updated.fields.map { field ->
            val item = previews[field.problem]
            if (item == null || field.kind !in transcriptKinds || updated.edits.any { it.change.fieldId == field.id }) field
            else if (field.locked && field.origin == ReviewOrigin.USER_PROVIDED && field.state == field.applied && item.sourceOf(field.kind) == null &&
                field.value.text == item.transcript(field.kind) && updated.applications.none { field.id in it.decisions })
                item.transcriptField(field.kind, field.id, requireNotNull(field.problem)).copy(evidenceAllowed = field.evidenceAllowed)
            else if (field.locked || field.state != ReviewState.PENDING || field.applied != ReviewState.PENDING) field
            else field.copy(value = ReviewValue(text = item.transcript(field.kind)))
        })
    }

    companion object {
        fun verified(snapshot: Snapshot, receipt: IntakeReceipt, dialogue: ReviewDialogue, forErrors: Boolean = false, textOnly: Boolean = false): TranscriptBatch? {
            if (!receipt.transcriptionAllowed || !snapshot.preferences.autoConsent || !snapshot.preferences.autoAnalysis || !forErrors && !textOnly && receipt.images.isEmpty()) return null
            val task = snapshot.tasks.singleOrNull { it.id == receipt.taskId && it.id == dialogue.sourceTaskId && it.itemId == receipt.sourceId } ?: return null
            val source = snapshot.items.singleOrNull { it.id == receipt.sourceId } ?: return null
            if (forErrors && (!task.possiblySent || task.intakeDispatchStamp != receipt.dispatchStamp() || receipt.responseDigest.isEmpty())) return null
            val dispatched = if (task.intakeDispatchStamp.isEmpty()) task.possiblySent && (source.inputVersion > receipt.version || receipt.digest == dialogue.inputDigest)
                else task.intakeDispatchStamp == receipt.dispatchStamp()
            if (!task.automatic || !dispatched || task.kind != TaskKind.ORGANIZE || task.stage !in setOf(TaskStage.APPLY, TaskStage.DONE) ||
                task.status !in setOf(TaskStatus.RUNNING, TaskStatus.NEEDS_CONFIRMATION, TaskStatus.COMPLETED) ||
                receipt.id != source.currentIntakeId || dialogue.itemId != source.id || source.archived || Captures.blocked(snapshot, source.id) ||
                dialogue.invalidReason.isNotBlank() || task.inputVersion != source.inputVersion || task.inputDigest != dialogue.inputDigest ||
                dialogue.inputVersion != source.inputVersion || dialogue.inputDigest != TaskQueue.digest(snapshot, source.id) ||
                receipt.version > source.inputVersion ||
                receipt.images != dialogue.images || receipt.images != runCatching { ImageInputs.sources(snapshot, source.id) }.getOrNull() ||
                receipt.targets.map { it.itemId } != dialogue.targets.map { it.itemId }) return null
            if (receipt.responseDigest.isNotEmpty() && receipt.responseDigest != transcriptDigest(task.artifact)) return null
            val raw = runCatching { IntakeAnalysis.decode(task.artifact).first }.getOrNull() ?: return null
            if (raw.items.size != receipt.targets.count { it.splitFrom == null } || raw.segments.any { segment -> receipt.images.none { it.mediaId == segment.mediaId } }) return null
            val firstValues = dialogue.applications.flatMap { it.changes }.asReversed().associate { it.fieldId to it.before }
            if (receipt.responseDigest.isEmpty() && receipt.targets.any { target ->
                    val field = IntakeBodies.text(dialogue, target.position)
                    (firstValues[field.id] ?: field.value).text != raw.items[target.position].text &&
                        !(receipt.targets.size == 1 && field.locked && !source.aiFilledText && field.value.text == source.text && field.origin == ReviewOrigin.USER_PROVIDED)
                }) return null
            val originals = buildMap {
                for (image in receipt.images) {
                    val segments = raw.segments.filter { it.mediaId == image.mediaId }
                    val fields = dialogue.fields.filter { it.kind == ReviewKind.SEGMENT && it.value.segment?.mediaId == image.mediaId }
                    if (fields.size < segments.size) continue
                    fields.zip(segments).forEach { (field, segment) ->
                        val bound = (firstValues[field.id] ?: field.value).segment
                        if (bound?.mediaId == image.mediaId && bound.cropVersion == image.cropVersion && bound.text == segment.text &&
                            (segment.cropVersion == 0L || segment.cropVersion == image.cropVersion)) put(field.id, segment)
                    }
                }
            }
            return TranscriptBatch(snapshot, receipt, dialogue, raw, originals)
        }
    }
}
