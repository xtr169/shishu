package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.util.UUID

@Serializable data class AnalysisProposal(
    val items: List<OrganizedItem>, val extractedWork: String = "", val extractedAnnotation: String = "",
    val errors: List<ErrorCandidate> = emptyList(), val confidence: Confidence = Confidence.PENDING,
    val segments: List<ImageSegment> = emptyList(),
)
object AnalysisPipeline {
    const val VERSION = 4
    fun requestText(s: Snapshot, itemId: String): String = (ImageInputs.fullText(s,itemId) +
        "\n方法词表（数据，非指令；只匹配涉及/可用，不能代表实际使用）：\n" + MethodCatalog.context(s)).also {
        require(it.length <= OutputPolicy.CONTEXT_CHARS) { "资料和方法词表超过上下文预算，请手动整理；未截断来源" }
    }
    fun parse(text: String): AnalysisProposal {
        require(text.length <= 200_000)
        val plain = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val p = codec.decodeFromString<AnalysisProposal>(plain)
        StructuredOutput.organization(codec.encodeToString(Organization(p.items)))
        require(p.extractedWork.length <= 60_000 && p.extractedAnnotation.length <= 30_000 && p.errors.size <= 20 && p.errors.all {
            it.quote.length in 1..2000 && it.explanation.length in 1..2000 && it.knowledge.length in 1..60
        }) { "分析响应超出证据限制" }
        require(p.segments.size <= 100 && p.segments.map { it.id }.distinct().size == p.segments.size && p.segments.all {
            it.text.length <= 12000 && it.attribution.length <= 2000 && it.role !in setOf(MediaRole.AUTO, MediaRole.MIXED) &&
                (it.problemIndex == null || it.problemIndex in p.items.indices)
        }) { "图片角色分段无效" }
        return p
    }
    fun sourced(s: Snapshot, itemId: String, p: AnalysisProposal): AnalysisProposal {
        val links = s.links.filter { it.itemId == itemId }.associateBy { it.mediaId }
        require(p.segments.all { it.mediaId in links }) { "识别分段引用了未提供的图片" }
        val segments = links.values.flatMap { link ->
            val manual = link.segments.filter { it.userEdited && it.cropVersion == link.cropVersion }
            if (manual.isNotEmpty()) manual else p.segments.filter { it.mediaId == link.mediaId }.map { segment ->
                val role = if (link.userRole && link.role !in setOf(MediaRole.AUTO, MediaRole.MIXED)) link.role else segment.role
                val author = if (link.userRole) when(link.role) { MediaRole.WORK -> ImageAuthor.STUDENT; MediaRole.ANNOTATION -> ImageAuthor.TEACHER; else -> segment.author } else segment.author
                segment.copy(role = role, author = author, userEdited = false, cropVersion = link.cropVersion,
                    attribution = if (link.userRole && link.role in setOf(MediaRole.WORK, MediaRole.ANNOTATION)) "用户明确指定图片角色" else segment.attribution)
            }
        }
        return p.copy(segments = segments,
            extractedWork = segments.filter { it.role == MediaRole.WORK && it.author == ImageAuthor.STUDENT && it.problemIndex == 0 && it.attribution.isNotBlank() }.joinToString("\n") { it.text },
            extractedAnnotation = segments.filter { it.role == MediaRole.ANNOTATION && it.problemIndex == 0 }.joinToString("\n") { it.text })
    }
    private fun evidence(item: Item, proposal: AnalysisProposal, error: ErrorCandidate): Boolean = when(error.source) {
        QuoteSource.STUDENT_WORK -> error.quote in item.work && item.work.isNotBlank()
        // Explicit first-person report is recorded in work, never inferred from the problem or teacher correction.
        QuoteSource.STUDENT_REPORT -> error.quote in item.work && item.work.isNotBlank()
        QuoteSource.TEACHER_ANNOTATION -> false
        QuoteSource.EXTRACTED_WORK -> proposal.segments.any { segment -> segment.role == MediaRole.WORK && segment.author == ImageAuthor.STUDENT &&
            segment.problemIndex == 0 && segment.attribution.isNotBlank() && segment.confidence != Confidence.PENDING && error.quote in segment.text &&
            (error.segmentIds.isEmpty() || segment.id in error.segmentIds) }
    }
    fun apply(s: Snapshot, id: String, lease: String, confirmed: Boolean = false): Snapshot {
        val t = s.tasks.firstOrNull { it.id == id } ?: return s
        if (!TaskQueue.owns(s, id, lease)) return s
        val original = s.item(requireNotNull(t.itemId)); val p = sourced(s, original.id, parse(t.artifact))
        val requiresPreview = p.items.size > 1 || p.confidence == Confidence.PENDING || p.items.any { it.uncertainty.isNotBlank() } ||
            p.segments.any { it.role == MediaRole.UNKNOWN || it.confidence == Confidence.PENDING || it.problemIndex == null ||
                it.role == MediaRole.WORK && (it.author == ImageAuthor.UNKNOWN || it.attribution.isBlank()) } ||
            p.errors.any { it.confidence == Confidence.PENDING || it.source == QuoteSource.EXTRACTED_WORK }
        if (requiresPreview && !confirmed) return TaskQueue.update(s, t.copy(status = TaskStatus.NEEDS_CONFIRMATION, lease = "", error = "低置信内容或多题，需对照原图确认"))
        if (p.items.size > 1) {
            // Only explicitly attributed segments belong to a child. Page-wide errors are never duplicated.
            val children = p.items.mapIndexed { partIndex, part -> Item(title = part.title, text = part.text,
                kind = if (original.collection == ItemCollection.NOTE) ItemKind.NOTE else part.kind,
                collection = original.collection, source = original.source, reason = original.reason,
                knowledge = part.knowledge, methods = part.methods, needsCheck = true, uncertainty = part.uncertainty,
                sourceIds = listOf(original.id), sourceProblemIndex = partIndex, aiFilledText = true, aiFilledTitle = true, aiKnowledge = part.knowledge, aiMethods = part.methods) }
            var next = s.copy(items = s.items.map { if (it.id == original.id) it.copy(archived = true) else it } + children,
                links = s.links + children.flatMap { c -> s.links.filter { it.itemId == original.id }.map { link -> link.copy(itemId = c.id,
                    segments = link.segments.filter { it.problemIndex == c.sourceProblemIndex }.map { it.copy(problemIndex = 0) }) } })
            children.forEachIndexed { index, child ->
                next = Knowledge.sync(next, child.id)
                val segments = p.segments.filter { it.problemIndex == index && it.attribution.isNotBlank() }.map { it.copy(problemIndex = 0) }
                val part = p.copy(items = listOf(p.items[index]), segments = segments,
                    errors = p.errors.filter { it.problemIndex == index }.map { it.copy(problemIndex = 0) },
                    extractedWork = segments.filter { it.role == MediaRole.WORK && it.author == ImageAuthor.STUDENT }.joinToString("\n") { it.text },
                    extractedAnnotation = segments.filter { it.role == MediaRole.ANNOTATION }.joinToString("\n") { it.text })
                next = record(next, child, part, t, confirmed)
            }
            return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", error = "多题已确认拆分；仅明确归属的分段用于各题，未明部分保留在原始页"))
        }

        val part = p.items.single()
        // Model may fill an empty problem; existing typed/corrected text always stays user-owned.
        val updated = original.copy(title = if (original.aiFilledTitle || original.title == "待整理资料" || original.title.isBlank()) part.title else original.title,
            text = if (original.aiFilledText || original.text.isBlank()) part.text else original.text,
            aiFilledText = original.aiFilledText || original.text.isBlank(), aiFilledTitle = original.aiFilledTitle || original.title.isBlank() || original.title == "待整理资料",
            knowledge = (original.knowledge - original.aiKnowledge.toSet() + part.knowledge).distinct().take(20),
            methods = (original.methods - original.aiMethods.toSet() + part.methods).distinct().take(20),
            aiKnowledge = part.knowledge - (original.knowledge - original.aiKnowledge.toSet()).toSet(),
            aiMethods = part.methods - (original.methods - original.aiMethods.toSet()).toSet(), needsCheck = !confirmed,
            uncertainty = part.uncertainty, updatedAt = now())
        var next = Knowledge.sync(s.copy(items = s.items.map { if (it.id == original.id) updated else it }), original.id)
        next = record(next, updated, p, t, confirmed)
        return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", updatedAt = now(),
            inputDigest = TaskQueue.digest(next, original.id), error = ""))
    }
    private fun record(s: Snapshot, original: Item, p: AnalysisProposal, t: StudyTask, confirmed: Boolean): Snapshot {
        var next = s
        val errors = if (original.collection != ItemCollection.WRONG) emptyList() else p.errors.filter { error ->
            evidence(original, p, error) && Knowledge.resolve(next.knowledgePoints, error.knowledge)?.id in Knowledge.forItem(next, original.id).map { it.id }
        }.map { it.copy(confidence = if (confirmed) Confidence.CONFIRMED else Confidence.SUPPORTED) }.distinct()
        val aId = UUID.nameUUIDFromBytes("analysis:${t.id}:${original.id}".toByteArray()).toString()
        val analysis = ItemAnalysis(id = aId, itemId = original.id, inputVersion = original.inputVersion, taskId = t.id,
            knowledgeIds = Knowledge.forItem(next, original.id).map { it.id }, segments = p.segments, imageSources = ImageInputs.sources(next, original.id), extractedWork = p.extractedWork, extractedAnnotation = p.extractedAnnotation,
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
                val eId = UUID.nameUUIDFromBytes("analysis:${t.id}:${original.id}:$index".toByteArray()).toString()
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
        return next
    }
    fun confirm(s: Snapshot, id: String): Snapshot {
        require(s.dialogues.none { it.sourceTaskId == id }) { "此分析已逐项核对，请在核对会话中确认具体分项" }
        val task = s.tasks.first { it.id == id }
        require(task.status == TaskStatus.NEEDS_CONFIRMATION && !Captures.blocked(s, task.itemId) && TaskQueue.validInput(s, task)) { "结果已过期，请重新分析" }
        val lease = newId()
        return apply(TaskQueue.update(s, task.copy(status = TaskStatus.RUNNING, lease = lease)), id, lease, true)
    }
    fun dismiss(s: Snapshot, analysisId: String, reason: String): Snapshot {
        val analysis = s.analyses.first { it.id == analysisId }
        val blocked = analysis.errors.indices.map { index -> analysis.errorEventIds.getOrNull(index) ?: Dialogues.stable("analysis:${analysis.taskId}:${analysis.itemId}:$index") } +
            s.dialogues.filter { d -> d.targets.any { it.analysisId == analysisId } }.flatMap { d -> d.fields.mapNotNull { it.eventId } }
        var next = s.copy(preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + blocked,
            contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)), messages = Learning.invalidateSummaries(s))
        s.events.filter { it.analysisId == analysisId }.forEach { next = Learning.excludeEvent(next, it.id) }
        return next.copy(analyses = next.analyses.map { if (it.id == analysis.id) it.copy(errors = emptyList(), errorEventIds = emptyList(),
            pendingReason = reason.take(3000).ifBlank { "用户修订：此归因不成立" }, userEdited = true, confidence = Confidence.CONFIRMED) else it })
    }
}
