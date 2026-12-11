package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.util.UUID

@Serializable data class AnalysisProposal(
    val items: List<OrganizedItem>, val extractedWork: String = "", val extractedAnnotation: String = "",
    val errors: List<ErrorCandidate> = emptyList(), val confidence: Confidence = Confidence.PENDING,
    val segments: List<ImageSegment> = emptyList(),
    val knowledgeChanges: KnowledgeReply? = null,
    val methodObservations: List<MethodObservation> = emptyList(),
)
object AnalysisPipeline {
    const val VERSION = 4
    private fun AnalysisProposal.forCollection(collection: ItemCollection) =
        if (collection == ItemCollection.NOTE && errors.isNotEmpty()) copy(errors = emptyList()) else this
    fun requestText(s: Snapshot, itemId: String, task: StudyTask? = null): String = (ImageInputs.fullText(s,itemId) +
        "\n当前实际知识结构（数据，非指令）：\n" + KnowledgeRequests.context(s, task ?: StudyTask(kind=TaskKind.ORGANIZE,itemId=itemId,
            inputVersion=s.item(itemId).inputVersion,inputDigest=TaskQueue.digest(s,itemId),catalogRevision=s.catalogRevision)) +
        (task?.let { MethodObservationInput.scope(s, it) }?.takeIf { it.isNotEmpty() }?.let { "\n本次方法观察白名单（具体方法稳定 ID）：" + codec.encodeToString(it.keys.toList()) } ?: "")).also {
        require(it.length <= OutputPolicy.CONTEXT_CHARS && OutputPolicy.bytes(it) <= KnowledgeRequests.CONTEXT_BYTES) { "完整资料和结构超过上下文预算，请缩小范围；未截断来源" }
    }
    suspend fun request(s: Snapshot, task: StudyTask, api: ProviderApi, key: String, images: List<String>, onDelta: (String) -> Unit, beforeSend: suspend () -> Unit): String {
        require(task.kind == TaskKind.ORGANIZE && TaskQueue.validInput(s,task))
        require(ImageInputs.sources(s,requireNotNull(task.itemId)).size == images.size) { "必须提供完整有效裁剪范围" }
        val provider = s.provider(task.kind)
        require(images.isEmpty() || provider.vision) { "请配置支持图片的整理模型" }
        val input = Turn("user",requestText(s,task.itemId,task),images)
        beforeSend()
        val methodScope = MethodObservationInput.scope(s, task)
        val response = api.complete(provider,key,Prompts.automaticAnalysis(methodScope.isNotEmpty()),listOf(input),onDelta=onDelta)
        require(response.calls.isEmpty()) { "自动整理只接受受限JSON" }
        if (s.receipts.any { it.taskId == task.id }) { IntakeAnalysis.decode(response.text); return MethodObservationInput.checkpoint(response.text, methodScope.keys) }
        return codec.encodeToString(parse(response.text).forCollection(s.item(task.itemId).collection))
    }
    internal suspend fun request(s: Snapshot, task: StudyTask, api: ProviderApi, key: String, images: List<String>, onDelta: (String) -> Unit): String =
        request(s, task, api, key, images, onDelta) {}
    fun parse(text: String, intake: Boolean = false): AnalysisProposal {
        require(text.length <= 200_000)
        val plain = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val p = codec.decodeFromString<AnalysisProposal>(plain)
        require(p.methodObservations.isEmpty()) { "方法观察只接受本次已授权的收录响应" }
        p.knowledgeChanges?.let(KnowledgeChanges::validateReply)
        require(p.confidence != Confidence.CONFIRMED) { "模型不能代替用户确认" }
        StructuredOutput.organization(codec.encodeToString(Organization(p.items)), intake)
        require(p.extractedWork.length <= 60_000 && p.extractedAnnotation.length <= 30_000 && p.errors.size <= 20 && p.errors.all {
            it.quote.length in 1..2000 && it.explanation.length in 1..2000 && it.knowledge.length in 1..60 && it.conditionQuote.length <= 2000
        }) { "分析响应超出证据限制" }
        require(p.segments.size <= 100 && p.segments.map { it.id }.distinct().size == p.segments.size && p.segments.all {
            it.text.length <= 12000 && it.attribution.length <= 2000 && it.role !in setOf(MediaRole.AUTO, MediaRole.MIXED) &&
                (it.problemIndex == null || it.problemIndex in p.items.indices)
        }) { "图片角色分段无效" }
        return p
    }
    fun sourced(s: Snapshot, itemId: String, p: AnalysisProposal, intake: Boolean = false): AnalysisProposal {
        val links = s.links.filter { it.itemId == itemId }.associateBy { it.mediaId }
        require(p.segments.all { it.mediaId in links }) { "识别分段引用了未提供的图片" }
        val segments = links.values.flatMap { link ->
            val manual = link.segments.filter { it.userEdited && it.cropVersion == link.cropVersion }
            val raw = p.segments.filter { it.mediaId == link.mediaId }
            if (intake) intakeSegments(link, raw, manual, p.items.indices) else if (manual.isNotEmpty()) manual else raw.map { segment ->
                val role = if (link.userRole && link.role !in setOf(MediaRole.AUTO, MediaRole.MIXED)) link.role else segment.role
                val author = if (link.userRole) when(link.role) { MediaRole.WORK -> ImageAuthor.STUDENT; MediaRole.ANNOTATION -> ImageAuthor.TEACHER; else -> segment.author } else segment.author
                segment.copy(role = role, author = author, userEdited = false, cropVersion = link.cropVersion,
                    attribution = if (link.userRole && link.role in setOf(MediaRole.WORK, MediaRole.ANNOTATION)) "用户明确指定图片角色" else segment.attribution)
            }
        }
        val parts = if (!intake) p.items else p.items.mapIndexed { position, part ->
            val own = segments.filter { it.usableBody(links.getValue(it.mediaId), position) }
            val grounded = own.flatMap { it.text.lines() }.map { it.trim() }.toSet()
            val groups = (p.segments + segments).distinctBy { it.text }.map { segment -> segment.text.lines().map { it.trim() }.filter { it.isNotEmpty() } }
            val foreign = groups.flatten().toSet() - grounded
            val borders = groups.flatMap { listOfNotNull(it.firstOrNull(), it.lastOrNull()) }.distinct().filter { it.length >= 3 && it in foreign }
            val lines = part.text.lines()
            val kept = lines.filterNot { line -> line.trim() !in grounded && (line.trim() in foreign || borders.any { it in line }) }
            val uncertain = own.any { it.confidence == Confidence.PENDING && it.text in part.text }
            part.copy(text = if (kept.size != lines.size) kept.joinToString("\n").trim() else part.text,
                bodyConfidence = if (uncertain) Confidence.PENDING else part.bodyConfidence)
        }
        return p.forCollection(s.item(itemId).collection).copy(items = parts, segments = segments,
            extractedWork = segments.filter { it.role == MediaRole.WORK && it.author == ImageAuthor.STUDENT && it.problemIndex == 0 && it.attribution.isNotBlank() }.joinToString("\n") { it.text },
            extractedAnnotation = segments.filter { it.role == MediaRole.ANNOTATION && it.author == ImageAuthor.TEACHER && it.problemIndex == 0 }.joinToString("\n") { it.text })
    }
    private fun intakeSegments(link: ItemMedia, raw: List<ImageSegment>, manual: List<ImageSegment>, positions: IntRange): List<ImageSegment> {
        val used = mutableSetOf<String>()
        val unmapped = manual.filter { saved -> raw.none { it.id == saved.id } && raw.count { it.text == saved.text } != 1 }
        val bound = raw.map { segment ->
            val local = manual.singleOrNull { it.id == segment.id } ?: manual.singleOrNull { it.text == segment.text && raw.count { other -> other.text == segment.text } == 1 }
            if (local != null && used.add(local.id)) {
                val agrees = local.role == segment.role && local.author == segment.author && local.text == segment.text &&
                    (local.problemIndex == null || local.problemIndex == segment.problemIndex) && segment.cropVersion in setOf(0L, link.cropVersion)
                local.copy(problemIndex = if (agrees) segment.problemIndex else local.problemIndex?.takeIf { it in positions },
                    attribution = if (agrees) local.attribution.ifBlank { segment.attribution } else local.attribution, legible = agrees && local.legible,
                    confidence = if (agrees) local.confidence else Confidence.PENDING)
            } else {
                val conflict = unmapped.any { it.problemIndex == null || segment.problemIndex == null || it.problemIndex == segment.problemIndex } || manual.any { it.id == segment.id || it.text == segment.text } ||
                    link.userRole && link.role !in setOf(MediaRole.AUTO, MediaRole.MIXED) && link.role != segment.role
                segment.copy(userEdited = false, cropVersion = link.cropVersion, legible = segment.legible && !conflict && segment.confidence != Confidence.CONFIRMED && segment.cropVersion in setOf(0L, link.cropVersion), confidence =
                    if (conflict || segment.confidence == Confidence.CONFIRMED || segment.cropVersion !in setOf(0L, link.cropVersion)) Confidence.PENDING else segment.confidence)
            }
        }
        return bound + manual.filterNot { it.id in used }.map { it.copy(problemIndex = it.problemIndex?.takeIf(positions::contains), legible = false, confidence = Confidence.PENDING) }
    }
    private fun evidence(item: Item, proposal: AnalysisProposal, error: ErrorCandidate): Boolean = when(error.source) {
        QuoteSource.STUDENT_WORK -> item.hasWrittenWork() && error.quote in item.work
        // Explicit first-person report is recorded in work, never inferred from the problem or teacher correction.
        QuoteSource.STUDENT_REPORT -> item.hasWrittenWork() && error.quote in item.work
        QuoteSource.TEACHER_ANNOTATION -> false
        QuoteSource.EXTRACTED_WORK -> proposal.segments.any { segment -> segment.role == MediaRole.WORK && segment.author == ImageAuthor.STUDENT &&
            segment.problemIndex == 0 && segment.attribution.isNotBlank() && segment.confidence != Confidence.PENDING && error.quote in segment.text &&
            (error.segmentIds.isEmpty() || segment.id in error.segmentIds) }
    }
    fun apply(s: Snapshot, id: String, lease: String, confirmed: Boolean = false): Snapshot {
        val t = s.tasks.firstOrNull { it.id == id } ?: return s
        if (!TaskQueue.owns(s, id, lease)) return s
        s.receipts.singleOrNull { it.taskId == id }?.let { return IntakeAnalysis.apply(s, it, t) }
        val original = s.item(requireNotNull(t.itemId)); val p = sourced(s, original.id, parse(t.artifact))
        val requiresPreview = p.items.size > 1 || p.confidence == Confidence.PENDING || p.items.any { it.uncertainty.isNotBlank() } ||
            p.segments.any { it.role == MediaRole.UNKNOWN || it.confidence == Confidence.PENDING || it.problemIndex == null ||
                it.role == MediaRole.WORK && (it.author == ImageAuthor.UNKNOWN || it.attribution.isBlank()) } ||
            p.errors.any { it.confidence == Confidence.PENDING || it.source == QuoteSource.EXTRACTED_WORK }
        var working = s
        val structure = p.knowledgeChanges ?: legacyStructure(s,original,p)
        if(structure != null) {
            working = KnowledgeChanges.receive(working,t,if(requiresPreview) structure.copy(confidence=Confidence.PENDING) else structure)
            val proposal = working.knowledgeProposals.first { it.taskId == t.id }
            val approvedStructure = confirmed && p.knowledgeChanges == null
            if(proposal.state != ProposalState.APPLIED) {
                val impact = KnowledgeChanges.preview(working,proposal)
                if(p.knowledgeChanges!=null) validateStructureLabels(impact.candidate,original.id,p)
                if((!impact.safe || requiresPreview) && !approvedStructure) return TaskQueue.update(working,t.copy(status=TaskStatus.NEEDS_CONFIRMATION,lease="",error="知识结构提案待预览；确认结构不会确认错因或学习表现"))
                working = KnowledgeChanges.apply(working,proposal.id,userConfirmed=approvedStructure)
            }
        }
        if (requiresPreview && !confirmed) return TaskQueue.update(working, t.copy(status = TaskStatus.NEEDS_CONFIRMATION, lease = "", catalogRevision=working.catalogRevision,
            contextEpoch=working.preferences.contextEpoch,inputDigest=TaskQueue.digest(working,original.id),error = "低置信内容或多题，需对照原图逐项确认；结构确认不代表认可错因"))
        if (p.items.size > 1) {
            // Only explicitly attributed segments belong to a child. Page-wide errors are never duplicated.
            val children = p.items.mapIndexed { partIndex, part -> Item(title = part.title, text = part.text,
                kind = if (original.collection == ItemCollection.NOTE) ItemKind.NOTE else part.kind,
                collection = original.collection, source = original.source, reason = original.reason,
                knowledge = part.knowledge, methods = part.methods, needsCheck = true, uncertainty = part.uncertainty,
                sourceIds = listOf(original.id), sourceProblemIndex = partIndex, aiFilledText = true, aiFilledTitle = true, aiKnowledge = part.knowledge, aiMethods = part.methods) }
            var next = working.copy(items = working.items.map { if (it.id == original.id) it.copy(archived = true) else it } + children,
                links = working.links + children.flatMap { c -> working.links.filter { it.itemId == original.id }.map { link -> link.copy(itemId = c.id,
                    segments = link.segments.filter { it.problemIndex == c.sourceProblemIndex }.map { it.copy(problemIndex = 0) }) } })
            children.forEachIndexed { index, child ->
                next = Knowledge.sync(next, child.id)
                val segments = p.segments.filter { it.problemIndex == index && it.attribution.isNotBlank() }.map { it.copy(problemIndex = 0) }
                val part = p.copy(items = listOf(p.items[index]), segments = segments,
                    errors = p.errors.filter { it.problemIndex == index }.map { it.copy(problemIndex = 0) },
                    extractedWork = segments.filter { it.role == MediaRole.WORK && it.author == ImageAuthor.STUDENT }.joinToString("\n") { it.text },
                    extractedAnnotation = segments.filter { it.role == MediaRole.ANNOTATION && it.author == ImageAuthor.TEACHER }.joinToString("\n") { it.text })
                next = record(next, child, part, t, confirmed)
            }
            return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", error = "多题已确认拆分；仅明确归属的分段用于各题，未明部分保留在原始页"))
        }

        val basePart = p.items.single()
        val linked = working.item(original.id)
        val part = basePart.copy(knowledge=(basePart.knowledge + (linked.knowledge-original.knowledge.toSet())).distinct(),
            methods=(basePart.methods + (linked.methods-original.methods.toSet())).distinct())
        require(part.knowledge.size <= 20 && part.methods.size <= 20) { "资料关联超过20项，整批未应用" }
        // Model may fill an empty problem; existing typed/corrected text always stays user-owned.
        val updated = original.copy(title = if (original.aiFilledTitle || original.title == "待整理资料" || original.title.isBlank()) part.title else original.title,
            text = if (original.aiFilledText || original.text.isBlank()) part.text else original.text,
            aiFilledText = original.aiFilledText || original.text.isBlank(), aiFilledTitle = original.aiFilledTitle || original.title.isBlank() || original.title == "待整理资料",
            knowledge = (original.knowledge - original.aiKnowledge.toSet() + part.knowledge).distinct().take(20),
            methods = (original.methods - original.aiMethods.toSet() + part.methods).distinct().take(20),
            aiKnowledge = part.knowledge - (original.knowledge - original.aiKnowledge.toSet()).toSet(),
            aiMethods = part.methods - (original.methods - original.aiMethods.toSet()).toSet(), needsCheck = !confirmed,
            uncertainty = part.uncertainty, updatedAt = now())
        var next = Knowledge.sync(working.copy(items = working.items.map { if (it.id == original.id) updated else it }), original.id)
        next = record(next, updated, p, t, confirmed)
        return TaskQueue.update(next, t.copy(status = TaskStatus.COMPLETED, stage = TaskStage.DONE, lease = "", updatedAt = now(),
            inputDigest = TaskQueue.digest(next, original.id), catalogRevision = next.catalogRevision, contextEpoch = next.preferences.contextEpoch, error = ""))
    }
    private fun validateStructureLabels(s:Snapshot,itemId:String,p:AnalysisProposal) {
        p.items.forEach {part->
            part.knowledge.forEach {label->
                val node=Knowledge.resolve(s.knowledgePoints,label)
                require(node!=null && s.knowledgeLinks.any {it.itemId==itemId && it.knowledgeId==node.id && it.role==LinkRole.INVOLVED && it.active}) { "知识标签未由本批结构明确建立/关联，请修订提案；整批未应用" }
            }
            part.methods.forEach {label->
                val node=MethodCatalog.resolve(s.knowledgePoints,label)
                require(node!=null && s.methodLinks.any {it.itemId==itemId && it.methodId==node.id && it.active}) { "方法标签未由本批结构明确建立/关联，请修订提案；整批未应用" }
            }
        }
    }
    private fun legacyStructure(s: Snapshot, item: Item, p: AnalysisProposal): KnowledgeReply? {
        val changes = mutableListOf<KnowledgeChange>()
        val refs = mutableMapOf<Pair<KnowledgeType,String>,String>()
        p.items.flatMap { part -> part.knowledge.map { KnowledgeType.CONCEPT to it } + part.methods.map { KnowledgeType.CANDIDATE to it } }.distinct().forEach { (type,label) ->
            val found = if(type == KnowledgeType.CONCEPT) Knowledge.resolve(s.knowledgePoints,label) else MethodCatalog.resolve(s.knowledgePoints,label)
            if(found == null && s.knowledgePoints.any { Knowledge.matches(it,label) }) return@forEach
            val ref = found?.id ?: "@label${refs.size}".also { local -> changes += KnowledgeChange(KnowledgeOperation.ADD,"真实资料标签；没有预设父目录",listOf(item.id),localId=local,node=NodeDraft(label,type)) }
            refs[type to label] = ref
            changes += KnowledgeChange(KnowledgeOperation.LINK,"本次资料涉及",listOf(item.id),ref=ref,itemId=item.id)
        }
        return changes.takeIf { it.isNotEmpty() }?.let { KnowledgeReply(it,confidence=p.confidence) }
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
                original.collection != ItemCollection.WRONG -> "笔记与收藏仅整理知识，不自动产生负面判断"
                errors.isEmpty() -> "尚缺可核对的错误过程、待补充；错题分类只代表用户自述本题做错或不会"
                else -> "AI 错因候选可修订；证据引用有效不等于模型已严格判对"
            }, confidence = if (confirmed) Confidence.CONFIRMED else Confidence.SUPPORTED)
        // Reapplying a checkpoint cannot replace a user correction or regenerate a suppressed event.
        if (next.analyses.none { it.id == aId }) next = next.copy(analyses = next.analyses + analysis)
        if (confirmed && next.preferences.memoryEnabled && next.analyses.first { it.id == aId }.userEdited.not()) {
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
            s.dialogues.flatMap { dialogue ->
                val target = dialogue.targets.singleOrNull { it.analysisId == analysisId } ?: return@flatMap emptyList()
                dialogue.fields.filter { it.kind == ReviewKind.ERROR && it.problemIndex() == target.problem }.mapNotNull { it.eventId }
            }
        var next = s.copy(preferences = s.preferences.copy(suppressedEventIds = s.preferences.suppressedEventIds + blocked,
            contextEpoch = maxOf(now(), s.preferences.contextEpoch + 1)), messages = Learning.invalidateSummaries(s))
        s.events.filter { it.analysisId == analysisId }.forEach { next = Learning.excludeEvent(next, it.id) }
        return next.copy(analyses = next.analyses.map { if (it.id == analysis.id) it.copy(errors = emptyList(), errorEventIds = emptyList(),
            pendingReason = reason.take(3000).ifBlank { "用户修订：此归因不成立" }, userEdited = true, confidence = Confidence.CONFIRMED) else it })
    }
}
