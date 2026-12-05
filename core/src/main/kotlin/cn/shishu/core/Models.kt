package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val codec = Json { encodeDefaults = true; ignoreUnknownKeys = false }
fun now(): Long = System.currentTimeMillis()

@Serializable enum class ItemKind { QUESTION, NOTE }
@Serializable enum class LearningState { UNASSESSED, STUCK, UNDERSTOOD, VERIFIED }
@Serializable enum class EvidenceKind { ATTEMPT, STUCK, SELF_UNDERSTOOD, INDEPENDENT_CORRECT, CORRECTION }
@Serializable enum class TaskKind { ORGANIZE, HINT, EXPLAIN, ANALYZE, SEARCH, SUMMARY, VARIANT, CHECK, MEMORY, REVIEW, KNOWLEDGE }
@Serializable enum class JobState { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED }
@Serializable enum class Protocol { RESPONSES, CHAT }
@Serializable enum class MediaRole { AUTO, QUESTION, WORK, ANNOTATION, NOTE, MIXED, UNKNOWN }

@Serializable data class Item(
    val id: String = newId(), val kind: ItemKind = ItemKind.QUESTION,
    val title: String = "", val text: String = "", val work: String = "", val annotation: String = "",
    val source: String = "补充", val reason: String = "收藏", val knowledge: List<String> = emptyList(),
    val methods: List<String> = emptyList(), val sourceIds: List<String> = emptyList(),
    val relatedIds: List<String> = emptyList(), val createdAt: Long = now(), val updatedAt: Long = now(),
    val archived: Boolean = false, val needsCheck: Boolean = false, val uncertainty: String = "",
    val generated: Boolean = false, val trainingGoal: String = "", val answer: String = "",
    val verification: String = "未核验", val deferredUntil: Long = 0, val originalText: String = "", val checkReport: String = "",
    val collection: ItemCollection = ItemCollection.SAVED, val inputVersion: Long = 1,
    val currentIntakeId: String? = null,
    val aiFilledText: Boolean = false, val aiFilledTitle: Boolean = false,
    val aiKnowledge: List<String> = emptyList(), val aiMethods: List<String> = emptyList(), val sourceProblemIndex: Int? = null,
    val workSource: TranscriptSource? = null, val annotationSource: TranscriptSource? = null,
    val transcriptHolds: List<TranscriptHold> = emptyList(),
)
@Serializable data class Media(val id: String = newId(), val file: String, val sha256: String, val size: Long, val mime: String, val sourceId: String? = null, val crop: CropSpec? = null)
@Serializable data class ItemMedia(val itemId: String, val mediaId: String, val role: MediaRole = MediaRole.AUTO,
    val effectiveMediaId: String? = null, val choice: ImageChoice = ImageChoice.UNCONFIRMED,
    val crop: CropSpec? = null, val cropVersion: Long = 0, val userRole: Boolean = false,
    val segments: List<ImageSegment> = emptyList(), val order: Int = 0, val legacyRoles: List<MediaRole> = emptyList())
@Serializable data class LearningEvent(
    val id: String = newId(), val itemId: String, val kind: EvidenceKind, val detail: String,
    val time: Long = now(), val excluded: Boolean = false, val hintLevel: Int = 0,
    val topicIds: List<String> = emptyList(), val origin: EvidenceOrigin = EvidenceOrigin.SELF_REPORT,
    val analysisId: String? = null, val inputVersion: Long? = null,
    val methodSittingId: String? = null,
)
@Serializable data class Memory(
    val id: String = newId(), val itemId: String, val text: String, val eventIds: List<String>,
    val updatedAt: Long = now(), val userEdited: Boolean = false,
)
@Serializable data class Message(
    val id: String = newId(), val itemId: String? = null, val role: String,
    val text: String, val time: Long = now(), val task: TaskKind = TaskKind.HINT,
    val status: String = "完成", val citations: List<String> = emptyList(), val review: String = "",
)
@Serializable data class ImportJob(
    val id: String = newId(), val itemId: String, val state: JobState = JobState.QUEUED,
    val attempts: Int = 0, val error: String = "", val proposal: String = "", val updatedAt: Long = now(),
)
@Serializable data class Provider(
    val id: String = newId(), val name: String = "自定义提供商", val baseUrl: String = "https://api.openai.com/v1",
    val protocol: Protocol = Protocol.RESPONSES, val model: String = "", val effort: String = "",
    val supportedEfforts: List<String> = emptyList(), val vision: Boolean = false, val tools: Boolean = false,
    val stream: Boolean = true, val outputTokens: Int = 2048, val timeoutSeconds: Int = 90,
    val capabilityReport: String = "未测试；能力声明由用户配置",
    val capabilityEvidence: CapabilityEvidence? = null,
)
@Serializable data class Preferences(
    val defaultProviderId: String? = null, val overrides: Map<TaskKind, String> = emptyMap(),
    val theme: String = "system", val fontScale: Float = 1f, val motion: String = "system",
    val memoryEnabled: Boolean = true, val tutoringStyle: String = "解释关键步骤怎么自然想到",
    val reviewMinutes: Int = 15, val suppressedEventIds: Set<String> = emptySet(),
    val contextEpoch: Long = 0,
    val autoAnalysis: Boolean = false, val autoConsent: Boolean = false,
    val importCollection: ItemCollection = ItemCollection.WRONG,
    val errorLineHolds: List<ErrorLineHold> = emptyList(),
    val autoMethodEvidence: Boolean = true, val methodConsentEpoch: Long = 0,
)
@Serializable data class ReviewSession(
    val id: String = newId(), val itemIds: List<String>, val minutes: Int, val topic: String,
    val createdAt: Long = now(), val completedIds: List<String> = emptyList(), val skippedIds: List<String> = emptyList(),
)
@Serializable data class Snapshot(
    val schema: Int = 7, val items: List<Item> = emptyList(), val media: List<Media> = emptyList(),
    val links: List<ItemMedia> = emptyList(), val events: List<LearningEvent> = emptyList(),
    val memories: List<Memory> = emptyList(), val messages: List<Message> = emptyList(),
    val jobs: List<ImportJob> = emptyList(), val providers: List<Provider> = emptyList(),
    val preferences: Preferences = Preferences(), val reviews: List<ReviewSession> = emptyList(),
    val knowledgePoints: List<KnowledgePoint> = emptyList(), val knowledgeLinks: List<ItemKnowledgeLink> = emptyList(),
    val analyses: List<ItemAnalysis> = emptyList(), val tasks: List<StudyTask> = emptyList(),
    val captures: List<CaptureSession> = emptyList(), val pendingImages: List<PendingImage> = emptyList(),
    val dialogues: List<ReviewDialogue> = emptyList(), val reviewTurns: List<ReviewTurn> = emptyList(),
    val methodLinks: List<ItemMethodLink> = emptyList(), val methodAttempts: List<MethodAttempt> = emptyList(),
    val masteryVersion: Int = Mastery.VERSION,
    val catalogRevision: Long = 0,
    val knowledgeProposals: List<KnowledgeProposal> = emptyList(),
    val knowledgeHistory: List<KnowledgeRevision> = emptyList(),
    val receipts: List<IntakeReceipt> = emptyList(),
)

fun Snapshot.item(id: String): Item = items.firstOrNull { it.id == id } ?: error("题目不存在或已删除")
fun Item.forContext(): Item = copy(text = text.take(9000) + if (text.length > 9000) "\n（正文因上下文预算截断，缺失部分不能猜测）" else "",
    work = work.take(4000), annotation = annotation.take(2000), originalText = "", answer = "", checkReport = "",
    uncertainty = uncertainty.take(600), trainingGoal = trainingGoal.take(600), sourceIds = sourceIds.take(8), relatedIds = relatedIds.take(8), transcriptHolds = emptyList(),
    workSource = workSource?.let { TranscriptSource(it.origin) }, annotationSource = annotationSource?.let { TranscriptSource(it.origin) })
fun Snapshot.provider(task: TaskKind): Provider =
    providers.firstOrNull { it.id == (preferences.overrides[task] ?: preferences.defaultProviderId) }
        ?: error("请先在设置中配置当前任务的模型提供商")

fun Snapshot.evidenceEvents(): List<LearningEvent> {
    val byId = items.associateBy { it.id }
    val accepted = analyses.filter { it.confidence != Confidence.PENDING && it.sourceCurrent(this) }.map { it.id }.toHashSet()
    return events.filter { e -> !e.excluded && e.id !in preferences.suppressedEventIds &&
        byId[e.itemId]?.let { !it.archived && (e.inputVersion == null || e.inputVersion == it.inputVersion) } == true &&
        (e.analysisId == null || e.analysisId in accepted) }
}
fun Snapshot.learningState(id: String): LearningState = LibraryIndex.learningState(evidenceEvents().filter { it.itemId == id })
