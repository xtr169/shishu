package cn.shishu.core

import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable enum class TranscriptOrigin { AUTOMATIC, MANUAL, REVIEWED, REJECTED, UNSURE, PRESERVED }
@Serializable data class TranscriptPiece(val fieldId: String, val image: ImageSource, val uncertain: Boolean = false)
@Serializable data class TranscriptSource(val origin: TranscriptOrigin, val receiptId: String? = null,
    val pieces: List<TranscriptPiece> = emptyList(), val digest: String = "", val restricted: Boolean = false)
@Serializable data class TranscriptHold(val mediaId: String, val kind: ReviewKind, val allowedReceipt: String?)

internal val transcriptKinds = listOf(ReviewKind.WORK, ReviewKind.ANNOTATION)
internal val transcriptDenials = setOf(ReviewState.REJECTED, ReviewState.UNSURE)
private val genericAttribution = setOf("未知", "不明", "作者不明", "归属不明", "红笔", "红色", "手写", "题号相邻", "整图角色", "用户明确指定图片角色", "已人工编辑", "unknown")
internal fun ImageSegment.hasTranscriptBasis() = attribution.isNotBlank() && attribution.trim().lowercase() !in genericAttribution
internal fun ImageSegment.usableBody(link: ItemMedia, position: Int, reviewed: Boolean = false) = problemIndex == position &&
    mediaId == link.mediaId && cropVersion == link.cropVersion && role in setOf(MediaRole.QUESTION, MediaRole.NOTE) && text.isNotBlank() && hasTranscriptBasis() &&
    (!link.userRole || link.role in setOf(MediaRole.AUTO, MediaRole.MIXED, role)) && (reviewed || confidence == Confidence.SUPPORTED ||
    userEdited && confidence == Confidence.CONFIRMED || !userEdited && confidence == Confidence.PENDING && legible)
internal fun ImageSegment.belongsTo(kind: ReviewKind) = when (kind) {
    ReviewKind.WORK -> role == MediaRole.WORK && author == ImageAuthor.STUDENT
    ReviewKind.ANNOTATION -> role == MediaRole.ANNOTATION && author == ImageAuthor.TEACHER
    else -> false
}
internal fun transcriptDigest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
internal fun Item.transcript(kind: ReviewKind) = if (kind == ReviewKind.WORK) work else annotation
internal fun Item.sourceOf(kind: ReviewKind) = if (kind == ReviewKind.WORK) workSource else annotationSource
internal fun Item.withTranscript(kind: ReviewKind, text: String, source: TranscriptSource?) = when (kind) {
    ReviewKind.WORK -> copy(work = text, workSource = source)
    ReviewKind.ANNOTATION -> copy(annotation = text, annotationSource = source)
    else -> error("不是转录栏")
}
internal fun Item.autoOwns(kind: ReviewKind): Boolean = sourceOf(kind)?.let {
    it.origin == TranscriptOrigin.AUTOMATIC && it.digest == transcriptDigest(transcript(kind))
} == true

fun Item.transcriptLabel(kind: ReviewKind): String = when (sourceOf(kind)?.origin) {
    TranscriptOrigin.AUTOMATIC -> if (!autoOwns(kind)) "已有记录（来源未标注）" else if (transcript(kind).isEmpty()) "已撤回该栏的转录片段" else if (sourceOf(kind)!!.pieces.any { it.uncertain }) "AI 转录 · 有存疑片段（不作证据）" else if (sourceOf(kind)!!.restricted) "按修订归属转录 · 可查原行" else "自动转录（未人工核验）"
    TranscriptOrigin.MANUAL -> "手工记录"
    TranscriptOrigin.REVIEWED -> "已逐项核对"
    TranscriptOrigin.REJECTED -> "已标为有误，不自动填入"
    TranscriptOrigin.UNSURE -> "已标为存疑，不自动填入"
    TranscriptOrigin.PRESERVED -> "本机已保留，来源待核对"
    null -> if (transcript(kind).isNotEmpty()) "已有记录（来源未标注）" else ""
}

internal fun Item.reviewedTranscript(field: ReviewField, receiptId: String?): Item {
    val origin = when (field.applied) {
        ReviewState.PENDING -> return this
        ReviewState.REJECTED -> TranscriptOrigin.REJECTED
        ReviewState.UNSURE -> TranscriptOrigin.UNSURE
        ReviewState.CORRECT -> if (field.origin == ReviewOrigin.USER_PROVIDED) TranscriptOrigin.MANUAL else TranscriptOrigin.REVIEWED
    }
    val text = if (field.applied == ReviewState.CORRECT) field.value.text else if (autoOwns(field.kind)) "" else transcript(field.kind)
    return withTranscript(field.kind, text, TranscriptSource(origin, receiptId))
}

internal fun Item.transcriptField(kind: ReviewKind, id: String, problem: Int): ReviewField {
    val source = sourceOf(kind)?.origin
    val state = when (source) {
        TranscriptOrigin.REJECTED -> ReviewState.REJECTED
        TranscriptOrigin.UNSURE -> ReviewState.UNSURE
        TranscriptOrigin.MANUAL, TranscriptOrigin.REVIEWED -> ReviewState.CORRECT
        else -> ReviewState.PENDING
    }
    val origin = when {
        source == TranscriptOrigin.MANUAL -> ReviewOrigin.USER_PROVIDED
        state != ReviewState.PENDING -> ReviewOrigin.USER_REVIEWED_AI
        source == TranscriptOrigin.PRESERVED || transcript(kind).isNotEmpty() && !autoOwns(kind) -> ReviewOrigin.EXISTING
        else -> ReviewOrigin.AI_CANDIDATE
    }
    return ReviewField(id, kind, problem, ReviewValue(text = transcript(kind)), state, state,
        locked = state != ReviewState.PENDING || origin == ReviewOrigin.EXISTING, origin = origin)
}

internal fun Item.hasWrittenWork() = work.isNotBlank() && workSource?.origin !in setOf(TranscriptOrigin.AUTOMATIC, TranscriptOrigin.REJECTED, TranscriptOrigin.UNSURE, TranscriptOrigin.PRESERVED)
internal fun Item.isStudentInput() = work.isNotBlank() && workSource?.origin == TranscriptOrigin.MANUAL

internal fun ReviewDialogue.withSavedTranscripts(snapshot: Snapshot, ids: Set<String>) = copy(fields = fields.map { field ->
    val target = field.problem?.let { targets[it].itemId }
    if (field.kind !in transcriptKinds || target == null || target !in ids || field.locked || field.state != ReviewState.PENDING ||
        field.applied != ReviewState.PENDING || edits.any { it.change.fieldId == field.id }) field
    else field.copy(value = ReviewValue(text = snapshot.item(target).transcript(field.kind)))
})
