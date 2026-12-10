package cn.shishu.core

import kotlinx.serialization.Serializable

internal val reviewOperationId = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

@Serializable enum class ReviewKind { TITLE, TEXT, WORK, ANNOTATION, KNOWLEDGE, SEGMENT, ERROR, METHODS, METHOD_ATTEMPT }
@Serializable enum class ReviewState { PENDING, CORRECT, REJECTED, UNSURE }
@Serializable enum class ReviewOrigin { AI_CANDIDATE, USER_PROVIDED, USER_REVIEWED_AI, EXISTING }
/** Exactly one payload is permitted, according to the field's program-owned kind. */
@Serializable data class ReviewValue(val text: String = "", val labels: List<String> = emptyList(),
    val segment: ImageSegment? = null, val error: ErrorCandidate? = null, val performances: List<MethodPerformance> = emptyList())
@Serializable data class ReviewField(
    val id: String, val kind: ReviewKind, val problem: Int?, val value: ReviewValue,
    val state: ReviewState = ReviewState.PENDING, val applied: ReviewState = ReviewState.PENDING,
    val locked: Boolean = false, val origin: ReviewOrigin = ReviewOrigin.AI_CANDIDATE,
    val attemptId: String? = null, val attemptRevision: Int? = null,
    val legacyActive: Boolean = false, val evidenceAllowed: Boolean = false, val eventId: String? = null,
)
@Serializable data class ReviewChange(val fieldId: String, val before: ReviewValue, val after: ReviewValue,
    val reason: String)
/** Model cannot set confirmation, origin, event IDs, targets, or permissions. */
@Serializable data class ReviewReply(val schema: Int = 1, val dialogueId: String, val itemId: String,
    val inputVersion: Long, val inputDigest: String, val revision: Long, val images: List<ImageSource>,
    val message: String, val changes: List<ReviewChange>, val unresolved: List<String>)
@Serializable data class ReviewEdit(val change: ReviewChange, val userProvided: Boolean = false, val taskId: String? = null)
@Serializable enum class ReviewDisposition { WRITTEN, UNCHANGED, RECORDED, BLOCKED }
@Serializable data class ReviewResult(val disposition: ReviewDisposition, val reason: String)
@Serializable data class ReviewApplication(val id: String, val time: Long = now(), val revision: Long,
    val changes: List<ReviewChange>, val decisions: Map<String, ReviewState>, val origins: Map<String, ReviewOrigin>,
    val intent: Map<String, ReviewState> = emptyMap(), val results: Map<String, ReviewResult> = emptyMap()) {
    val requestedIds get() = intent.keys.ifEmpty { decisions.keys }
}
@Serializable data class ReviewTarget(val problem: Int, val itemId: String, val analysisId: String,
    val version: Long? = null, val digest: String = "")
@Serializable data class ReviewDialogue(
    val id: String = newId(), val itemId: String, val sourceTaskId: String, val sourceAnalysisId: String? = null,
    val inputVersion: Long, val inputDigest: String, val contextEpoch: Long, val images: List<ImageSource>,
    val sourceNotes: List<String> = emptyList(),
    val revision: Long = 1, val invalidReason: String = "", val targets: List<ReviewTarget>, val fields: List<ReviewField>,
    val edits: List<ReviewEdit> = emptyList(), val unresolved: List<String> = emptyList(), val draft: String = "",
    val applications: List<ReviewApplication> = emptyList(), val createdAt: Long = now(),
)
@Serializable data class ReviewTurn(val id: String = newId(), val dialogueId: String, val taskId: String,
    val role: String, val text: String, val time: Long = now())
