package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.util.UUID

@Serializable data class AnalysisProposal(
    val items: List<OrganizedItem>, val extractedWork: String = "", val extractedAnnotation: String = "",
    val errors: List<ErrorCandidate> = emptyList(), val confidence: Confidence = Confidence.PENDING,
)
object AnalysisPipeline {
    const val VERSION = 2
    fun parse(text: String): AnalysisProposal {
        require(text.length <= 200_000)
        val plain = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val p = codec.decodeFromString<AnalysisProposal>(plain)
        StructuredOutput.organization(codec.encodeToString(Organization(p.items)))
        require(p.extractedWork.length <= 60_000 && p.extractedAnnotation.length <= 30_000 && p.errors.size <= 20 && p.errors.all {
            it.quote.length in 1..2000 && it.explanation.length in 1..2000 && it.knowledge.length in 1..60
        }) { "分析响应超出证据限制" }
        return p
    }
    private fun evidence(item: Item, proposal: AnalysisProposal, error: ErrorCandidate): Boolean = when(error.source) {
        QuoteSource.STUDENT_WORK -> error.quote in item.work && item.work.isNotBlank()
        // Explicit first-person report is recorded in work, never inferred from the problem or teacher correction.
        QuoteSource.STUDENT_REPORT -> error.quote in item.work && item.work.isNotBlank()
        QuoteSource.TEACHER_ANNOTATION -> false
        QuoteSource.EXTRACTED_WORK -> error.quote in proposal.extractedWork && proposal.extractedWork.isNotBlank()
    }
    fun apply(s: Snapshot, id: String, lease: String, confirmed: Boolean = false): Snapshot {
        val t = s.tasks.firstOrNull { it.id == id } ?: return s
        if (!TaskQueue.owns(s, id, lease)) return s
        val p = parse(t.artifact); val original = s.item(requireNotNull(t.itemId))
        val requiresPreview = p.items.size > 1 || p.confidence == Confidence.PENDING || p.items.any { it.uncertainty.isNotBlank() } ||
            p.errors.any { it.confidence == Confidence.PENDING || it.source == QuoteSource.EXTRACTED_WORK }
        if (requiresPreview && !confirmed) return TaskQueue.update(s, t.copy(status = TaskStatus.NEEDS_CONFIRMATION, lease = "", error = "低置信内容或多题，需对照原图确认"))
        if (p.items.size > 1) {
            // Never copy one page's student process/error to every child. Each child gets its own future evidence.
            val children = p.items.map { part -> Item(title = part.title, text = part.text,
                kind = if (original.collection == ItemCollection.NOTE) ItemKind.NOTE else part.kind,
                collection = original.collection, source = original.source, reason = original.reason,
                knowledge = part.knowledge, methods = part.methods, needsCheck = true, uncertainty = part.uncertainty,
                sourceIds = listOf(original.id)) }
            var next = s.copy(items = s.items.map { if (it.id == original.id) it.copy(archived = true) else it } + children,
                links = s.links + children.flatMap { c -> s.links.filter { it.itemId == original.id }.map { it.copy(itemId = c.id) } })
            children.forEach { next = Knowledge.sync(next, it.id) }
            return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", error = "多题已确认拆分；请分别补充学生过程"))
        }
        val part = p.items.single()
        // Model may fill an empty problem; existing typed/corrected text always stays user-owned.
        val updated = original.copy(title = if (original.title == "待整理资料" || original.title.isBlank()) part.title else original.title,
            text = original.text.ifBlank { part.text }, knowledge = (original.knowledge + part.knowledge).distinct().take(20),
            methods = (original.methods + part.methods).distinct().take(20), needsCheck = !confirmed,
            uncertainty = part.uncertainty, updatedAt = now())
        var next = Knowledge.sync(s.copy(items = s.items.map { if (it.id == original.id) updated else it }), original.id)
        val errors = if (original.collection != ItemCollection.WRONG) emptyList() else p.errors.filter { error ->
            evidence(original, p, error) && Knowledge.resolve(next.knowledgePoints, error.knowledge)?.id in Knowledge.forItem(next, original.id).map { it.id }
        }.map { it.copy(confidence = if (confirmed) Confidence.CONFIRMED else Confidence.SUPPORTED) }.distinct()
        val aId = UUID.nameUUIDFromBytes("analysis:${t.id}".toByteArray()).toString()
        val analysis = ItemAnalysis(id = aId, itemId = original.id, inputVersion = original.inputVersion, taskId = t.id,
            knowledgeIds = Knowledge.forItem(next, original.id).map { it.id }, extractedWork = p.extractedWork, extractedAnnotation = p.extractedAnnotation,
            errors = errors, pendingReason = when {
                original.collection != ItemCollection.WRONG -> "课堂重点/笔记/收藏仅整理知识，不自动产生负面判断"
                errors.isEmpty() -> "尚缺可核对的错误过程、待补充；错题分类只代表用户自述本题做错或不会"
                else -> "AI 错因候选可修订；证据引用有效不等于模型已严格判对"
            }, confidence = if (confirmed) Confidence.CONFIRMED else Confidence.SUPPORTED)
        // Reapplying a checkpoint cannot replace a user correction or regenerate a suppressed event.
        if (next.analyses.none { it.id == aId }) next = next.copy(analyses = next.analyses + analysis)
        if (next.preferences.memoryEnabled && next.analyses.first { it.id == aId }.userEdited.not()) {
            errors.forEachIndexed { index, error ->
                val topic = Knowledge.resolve(next.knowledgePoints, error.knowledge)!!
                val eId = UUID.nameUUIDFromBytes("analysis:${t.id}:$index".toByteArray()).toString()
                if (eId !in next.preferences.suppressedEventIds && next.events.none { it.id == eId }) {
                    val event = LearningEvent(id = eId, itemId = original.id, kind = EvidenceKind.STUCK,
                        detail = "AI推断 · ${error.category}：${error.explanation}\n依据：${error.quote}", topicIds = listOf(topic.id),
                        origin = EvidenceOrigin.AI_INFERENCE, analysisId = aId, inputVersion = original.inputVersion)
                    next = next.copy(events = next.events + event)
                    if (next.knowledgeLinks.none { it.itemId == original.id && it.knowledgeId == topic.id && it.role == LinkRole.EVALUATED })
                        next = next.copy(knowledgeLinks = next.knowledgeLinks + ItemKnowledgeLink(original.id, topic.id, LinkRole.EVALUATED,
                            EvidenceOrigin.AI_INFERENCE, error.confidence))
                }
            }
        }
        return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", updatedAt = now(),
            inputDigest = TaskQueue.digest(next, original.id), error = ""))
    }
    fun confirm(s: Snapshot, id: String): Snapshot {
        val task = s.tasks.first { it.id == id }
        require(task.status == TaskStatus.NEEDS_CONFIRMATION && TaskQueue.validInput(s, task)) { "结果已过期，请重新分析" }
        val lease = newId()
        return apply(TaskQueue.update(s, task.copy(status = TaskStatus.RUNNING, lease = lease)), id, lease, true)
    }
    fun dismiss(s: Snapshot, analysisId: String, reason: String): Snapshot {
        val analysis = s.analyses.first { it.id == analysisId }
        var next = s
        s.events.filter { it.analysisId == analysisId }.forEach { next = Learning.excludeEvent(next, it.id) }
        return next.copy(analyses = next.analyses.map { if (it.id == analysis.id) it.copy(errors = emptyList(),
            pendingReason = reason.take(3000).ifBlank { "用户修订：此归因不成立" }, userEdited = true, confidence = Confidence.CONFIRMED) else it })
    }
}
