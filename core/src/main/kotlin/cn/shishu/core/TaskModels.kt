package cn.shishu.core

import kotlinx.serialization.Serializable

@Serializable enum class TaskStatus { WAITING_CAPTURE, WAITING_CONFIG, WAITING_NETWORK, QUEUED, RUNNING, INTERRUPTED, PAUSED, FAILED, CANCELLED, STALE, NEEDS_CONFIRMATION, COMPLETED }
@Serializable enum class TaskStage { REQUEST, RESULT_SAVED, CHECK, APPLY, DONE }
@Serializable data class StudyTask(
    val id: String = newId(), val itemId: String? = null, val kind: TaskKind, val inputVersion: Long = 0,
    val inputDigest: String = "", val contextEpoch: Long = 0, val automatic: Boolean = false,
    val status: TaskStatus = TaskStatus.QUEUED, val stage: TaskStage = TaskStage.REQUEST,
    val attempts: Int = 0, val maxAttempts: Int = 3, val error: String = "", val request: String = "",
    val artifact: String = "", val checkArtifact: String = "", val responseId: String = newId(),
    val createdAt: Long = now(), val updatedAt: Long = now(), val nextAttemptAt: Long = 0,
    val lease: String = "", val generation: Int = 0,
    val startedAt: Long = 0, val phaseDetail: String = "", val manualRetry: Boolean = false,
    val possiblySent: Boolean = false,
    val captureResumeStatus: TaskStatus? = null,
    val dialogueId: String? = null, val dialogueRevision: Long = 0,
    val catalogRevision: Long = 0, val knowledgeSources: List<KnowledgeSource> = emptyList(),
    val knowledgeRoots: List<String> = emptyList(), val previousKnowledgeProposal: String? = null,
    val intakeDispatchStamp: String = "",
    val dispatchedWorkDigest: String = "",
    val methodConsentEpoch: Long? = null, val methodScope: Map<String, Long> = emptyMap(),
)
@Serializable enum class ErrorCategory { CONCEPT, METHOD, REASONING, CALCULATION, READING }
@Serializable enum class QuoteSource { STUDENT_WORK, STUDENT_REPORT, TEACHER_ANNOTATION, EXTRACTED_WORK }
@Serializable data class ErrorCandidate(
    val knowledge: String, val category: ErrorCategory, val quote: String, val explanation: String,
    val source: QuoteSource = QuoteSource.STUDENT_WORK, val confidence: Confidence = Confidence.PENDING,
    val segmentIds: List<String> = emptyList(), val problemIndex: Int? = null, val conditionQuote: String = "",
)
@Serializable data class ItemAnalysis(
    val id: String = newId(), val itemId: String, val inputVersion: Long, val taskId: String,
    val knowledgeIds: List<String> = emptyList(), val extractedWork: String = "", val extractedAnnotation: String = "",
    val errors: List<ErrorCandidate> = emptyList(), val pendingReason: String = "尚缺过程、待补充",
    val confidence: Confidence = Confidence.PENDING, val userEdited: Boolean = false, val updatedAt: Long = now(),
    val segments: List<ImageSegment> = emptyList(), val imageSources: List<ImageSource> = emptyList(),
    val errorEventIds: List<String> = emptyList(),
    val dialogueId: String? = null, val sourceItemId: String? = null, val sourceVersion: Long? = null,
)

fun ItemAnalysis.sourceCurrent(s: Snapshot): Boolean = sourceItemId == null ||
    s.items.any { it.id == sourceItemId && it.inputVersion == sourceVersion }

fun TaskStatus.displayName() = when(this) {
    TaskStatus.WAITING_CAPTURE -> "待完成收录"
    TaskStatus.WAITING_CONFIG -> "待配置模型"; TaskStatus.WAITING_NETWORK -> "等待网络"; TaskStatus.QUEUED -> "已排队"
    TaskStatus.RUNNING -> "处理中"; TaskStatus.INTERRUPTED -> "已中断 · 等待恢复"; TaskStatus.PAUSED -> "已暂停"
    TaskStatus.FAILED -> "失败 · 待重试"; TaskStatus.CANCELLED -> "已取消"; TaskStatus.STALE -> "输入已更新 · 已失效"
    TaskStatus.NEEDS_CONFIRMATION -> "待核对确认"; TaskStatus.COMPLETED -> "已完成"
}
fun TaskStage.displayName() = when(this) { TaskStage.REQUEST -> "识别 / 请求"; TaskStage.RESULT_SAVED -> "结果已保存"; TaskStage.CHECK -> "独立复核"; TaskStage.APPLY -> "归档与评估"; TaskStage.DONE -> "已归档" }
