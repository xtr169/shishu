package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable enum class KnowledgeOperation { ADD, UPDATE, MERGE, ARCHIVE, RESTORE, LINK }
@Serializable enum class ProposalState { PENDING, APPLIED, REJECTED, STALE }
/** Model-owned content has no authority, scores, attempts, provenance flags or database identity. */
@Serializable data class NodeDraft(
    val name: String, val type: KnowledgeType, val parent: String? = null, val crossParents: List<String> = emptyList(),
    val aliases: List<String> = emptyList(), val concept: String = "", val conditions: String = "",
    val steps: String = "", val pitfalls: String = "",
)
@Serializable data class KnowledgeChange(
    val operation: KnowledgeOperation, val reason: String, val sourceIds: List<String> = emptyList(),
    val localId: String? = null, val ref: String? = null, val expectedRevision: Long? = null,
    val node: NodeDraft? = null, val target: String? = null, val itemId: String? = null, val subtree: Boolean = false,
)
@Serializable data class KnowledgeReply(val changes: List<KnowledgeChange>, val explanation: String = "", val confidence: Confidence = Confidence.PENDING)
@Serializable data class KnowledgeSource(val itemId: String, val inputVersion: Long, val digest: String)
@Serializable data class KnowledgeProposal(
    val id: String = newId(), val taskId: String? = null, val request: String, val revision: Long, val contextEpoch: Long,
    val sources: List<KnowledgeSource>, val allowedNodeIds: List<String>, val reply: KnowledgeReply,
    val automatic: Boolean = false, val state: ProposalState = ProposalState.PENDING,
    val createdAt: Long = now(), val decidedAt: Long? = null, val result: String = "等待预览与确认", val previousId: String? = null,
    val agreedImpact: String? = null, val awaitsBodyOnly: Boolean = false,
    val cleanupIds: List<String> = emptyList(), // Program-owned local cleanup scope, never accepted from a model reply.
    val reviewDeferred: Boolean = false,
)
val KnowledgeProposal.needsDecision get() = state == ProposalState.PENDING && (reviewDeferred || agreedImpact == null && !awaitsBodyOnly)
@Serializable data class KnowledgeRevision(
    val id: String = newId(), val proposalId: String, val time: Long = now(), val revision: Long,
    val before: List<KnowledgePoint>, val after: List<KnowledgePoint>, val itemCount: Int, val attemptCount: Int,
    val userConfirmed: Boolean, val reason: String,
)
data class KnowledgeImpact(val before: List<KnowledgePoint>, val after: List<KnowledgePoint>, val itemIds: Set<String>,
    val attemptIds: Set<String>, val safe: Boolean, val warnings: List<String>, val candidate: Snapshot)
fun KnowledgeImpact.signature() = Dialogues.stable(listOf(before.sortedBy { it.id }, after.sortedBy { it.id }, itemIds.sorted(), attemptIds.sorted(), safe, warnings).toString())

object CatalogState {
    fun changed(before: Snapshot, candidate: Snapshot): Snapshot {
        if (before.knowledgePoints == candidate.knowledgePoints && before.knowledgeLinks == candidate.knowledgeLinks && before.methodLinks == candidate.methodLinks) return candidate
        val old = before.knowledgePoints.associateBy { it.id }
        return candidate.copy(catalogRevision = maxOf(candidate.catalogRevision, before.catalogRevision + 1), knowledgePoints = candidate.knowledgePoints.map { p ->
            old[p.id]?.let { prior -> if (prior != p && prior.revision >= p.revision) p.copy(revision = prior.revision + 1) else p } ?: p
        })
    }
    fun reconcile(before: Snapshot, candidate: Snapshot): Snapshot {
        val s = changed(before, candidate)
        return s.copy(knowledgeProposals = s.knowledgeProposals.map { p ->
            if (p.state == ProposalState.PENDING && !KnowledgeChanges.current(s, p)) p.copy(state = ProposalState.STALE, result = "目录、资料、任务或记忆上下文已改变；请重新提出整理要求") else p
        })
    }
}

/** Pure, bounded planner. Repository commits its returned snapshot in one Room transaction. */
object KnowledgeChanges {
    const val MAX_CHANGES = 40
    const val MAX_NODES = 200
    const val MAX_DEPTH = 32
    const val MAX_BYTES = 120_000
    private val local = Regex("@[a-zA-Z][a-zA-Z0-9_]{0,39}")
    fun requireMethodContent(conditions:String,steps:String) {
        val vague=setOf("所有题","任何题","任何题目","所有情况","任意情况","无条件","待补充","待核对","未知","略","想办法")
        require(conditions.trim().length>=4 && steps.trim().length>=6 && normalize(conditions) !in vague && normalize(steps) !in vague) { "具体方法需明确适用条件和可执行步骤；笼统内容请用不评分的方法组或候选" }
    }
    fun parse(text: String): KnowledgeReply {
        require(OutputPolicy.bytes(text) <= MAX_BYTES) { "结构提议超过120000字节，请缩小范围" }
        return codec.decodeFromString<KnowledgeReply>(text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).also(::validateReply)
    }
    fun validateReply(reply: KnowledgeReply) {
        require(reply.changes.size in 1..MAX_CHANGES && reply.explanation.length <= 2000 && reply.confidence != Confidence.CONFIRMED &&
            OutputPolicy.bytes(codec.encodeToString(reply)) <= MAX_BYTES) { "提议数量/长度超限或模型试图代替用户确认" }
        reply.changes.forEach { c ->
            require(c.reason.length in 1..1000 && c.sourceIds.size <= 8 && c.sourceIds.distinct().size == c.sourceIds.size) { "变更必须说明理由和有限来源" }
            c.node?.let { n -> require(n.name.isNotBlank() && n.name.length <= 60 && n.aliases.size <= 30 && n.aliases.all { it.isNotBlank() && it.length <= 60 } &&
                (n.aliases + n.name).map(::normalize).distinct().size == n.aliases.size + 1 && n.crossParents.size <= 12 &&
                listOf(n.concept, n.conditions, n.steps, n.pitfalls).all { it.length <= 12000 }) { "节点名称/内容/别名超限或重复" }
                if(n.type == KnowledgeType.METHOD) requireMethodContent(n.conditions,n.steps)
            }
            when(c.operation) {
                KnowledgeOperation.ADD -> require(c.localId?.matches(local) == true && c.ref == null && c.expectedRevision == null && c.node != null && c.target == null && c.itemId == null && !c.subtree)
                KnowledgeOperation.UPDATE -> require(c.localId == null && c.ref != null && c.expectedRevision != null && c.node != null && c.target == null && c.itemId == null && !c.subtree)
                KnowledgeOperation.MERGE -> require(c.localId == null && c.ref != null && c.expectedRevision != null && c.node == null && c.target != null && c.itemId == null && !c.subtree)
                KnowledgeOperation.ARCHIVE -> require(c.localId == null && c.ref != null && c.expectedRevision != null && c.node == null && c.target == null && c.itemId == null)
                KnowledgeOperation.RESTORE -> require(c.localId == null && c.ref != null && c.expectedRevision != null && c.node == null && c.target == null && c.itemId == null && !c.subtree)
                KnowledgeOperation.LINK -> require(c.localId == null && c.ref != null && c.expectedRevision == null && c.node == null && c.target == null && c.itemId != null && !c.subtree)
            }
        }
        val additions = reply.changes.filter { it.operation == KnowledgeOperation.ADD }
        require(additions.map { it.localId }.distinct().size == additions.size) { "同批局部ID重复" }
        require(reply.changes.filter { it.operation !in setOf(KnowledgeOperation.ADD, KnowledgeOperation.LINK) }.map { it.ref }.distinct().size ==
            reply.changes.count { it.operation !in setOf(KnowledgeOperation.ADD, KnowledgeOperation.LINK) }) { "同一节点的修改请合为一个操作" }
    }
    fun current(s: Snapshot, p: KnowledgeProposal): Boolean = p.revision == s.catalogRevision && p.contextEpoch == s.preferences.contextEpoch &&
        (!p.automatic || s.preferences.autoAnalysis && s.preferences.autoConsent) &&
        p.sources.all { source -> s.items.any { it.id == source.itemId && !it.archived && it.inputVersion == source.inputVersion } &&
            !Captures.blocked(s, source.itemId) && TaskQueue.digest(s, source.itemId) == source.digest } &&
        (p.taskId == null || s.tasks.any { it.id == p.taskId && it.status !in setOf(TaskStatus.CANCELLED, TaskStatus.STALE, TaskStatus.PAUSED) })

    fun receive(s: Snapshot, task: StudyTask, reply: KnowledgeReply): Snapshot {
        val id = Dialogues.stable("knowledge-proposal:${task.id}")
        if(s.knowledgeProposals.any { it.id == id }) return s
        require(TaskQueue.validInput(s, task)) { "结构请求已失效" }
        val p = KnowledgeProposal(id = id, taskId = task.id, request = task.request.ifBlank { "依据本次收录资料整理相关知识" },
            revision = s.catalogRevision, contextEpoch = s.preferences.contextEpoch, sources = KnowledgeRequests.sources(s, task),
            allowedNodeIds = KnowledgeRequests.nodes(s, task).map { it.id }, reply = reply, automatic = task.automatic,
            previousId = task.previousKnowledgeProposal)
        preview(s, p)
        return s.copy(knowledgeProposals = s.knowledgeProposals.map { old ->
            if (old.id == p.previousId && old.state == ProposalState.PENDING) old.copy(state = ProposalState.REJECTED, result = "已有后续修订提案，未应用本版", decidedAt = now()) else old
        } + p)
    }
    fun preview(s: Snapshot, p: KnowledgeProposal, preserveActive: Boolean = false): KnowledgeImpact {
        validateReply(p.reply)
        require(current(s, p)) { "提案来源或目录版本已改变，请重新整理" }
        if(p.cleanupIds.isNotEmpty()) {
            val unused=LegacyPresets.unused(s.copy(knowledgeProposals=s.knowledgeProposals.filterNot {it.id==p.id})).map {it.id}.toSet()
            require(p.cleanupIds.all {it in unused}) { "清理预览后出现新的引用或修改，请重新预览；个人知识未被归档" }
        }
        val sourceIds = p.sources.map { it.itemId }.toSet()
        val original = s.knowledgePoints.associateBy { it.id }
        val newIds = p.reply.changes.filter { it.operation == KnowledgeOperation.ADD }.associate { it.localId!! to Dialogues.stable("${p.id}:${it.localId}") }
        require(newIds.values.none { it in original }) { "新增身份冲突" }
        fun ref(value: String): String = if (value.startsWith("@")) requireNotNull(newIds[value]) { "未知批内引用" } else {
            require(value in p.allowedNodeIds && value in original) { "引用未提供的节点ID，不能越权访问或覆盖" }; value
        }
        val points = original.toMutableMap()
        var next = s
        var safe = p.reply.confidence == Confidence.SUPPORTED
        val warnings = mutableListOf<String>()
        p.reply.changes.sortedBy { when(it.operation) { KnowledgeOperation.ADD -> 0; KnowledgeOperation.UPDATE -> 1; KnowledgeOperation.MERGE -> 2; KnowledgeOperation.ARCHIVE -> 3; KnowledgeOperation.RESTORE -> 4; KnowledgeOperation.LINK -> 5 } }.forEach { c ->
            require(c.sourceIds.all { it in sourceIds } && (c.sourceIds.isNotEmpty() || p.taskId?.let { id -> s.tasks.find { it.id == id }?.kind == TaskKind.ORGANIZE } != true)) { "变更来源未在本次选择的资料中" }
            fun draft(n: NodeDraft, id: String, old: KnowledgePoint? = null) = (old ?: KnowledgePoint(id = id, name = n.name)).copy(
                name = n.name.trim(), type = n.type, parentId = n.parent?.let(::ref), crossParents = n.crossParents.map(::ref), aliases = n.aliases,
                concept = n.concept, conditions = n.conditions, methods = n.steps, pitfalls = n.pitfalls,
                source = if(old != null) old.source else if(c.sourceIds.isEmpty()) "本次明确要求 · ${p.id}" else "来源资料 · ${c.sourceIds.joinToString()}",
                confidence = if(old?.confidence == Confidence.CONFIRMED) Confidence.CONFIRMED else p.reply.confidence,
                revision = (old?.revision ?: 0) + 1)
            if(c.operation == KnowledgeOperation.ADD) {
                val id = newIds.getValue(c.localId!!); val node = draft(c.node!!, id)
                // Equal words are not enough to merge identities. A fresh request must reference the real existing ID.
                require(points.values.none { it.type == node.type &&
                    (it.aliases + it.name).any { name -> normalize(name) in (node.aliases + node.name).map(::normalize) } }) { "同位置已有同名/别名节点（含归档）；请按ID核对、关联或显式恢复" }
                val methodRoles=setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP,KnowledgeType.CANDIDATE)
                val names=(node.aliases+node.name).map(::normalize).toSet()
                if(points.values.any { point ->
                    (point.type in methodRoles)==(node.type in methodRoles) && (point.aliases+point.name).any {normalize(it) in names}
                }) {
                    safe=false;warnings += "「${node.name}」与已有不同角色共用名称/别名；须核对身份，程序不会按名称合并。"
                }
                if(node.type == KnowledgeType.CANDIDATE) safe = false
                points[id] = node
            } else if(c.operation == KnowledgeOperation.LINK) {
                val id = ref(c.ref!!)
                val target = s.receipts.singleOrNull { it.taskId == p.taskId && it.sourceId in sourceIds }?.targets?.singleOrNull { it.itemId == c.itemId && id in it.nodeIds }
                require(c.itemId in sourceIds || target != null) { "只能关联本次明确选择的资料" }
                val point = requireNotNull(points[id]) { "关联的节点尚未建立" }; require(point.active)
                if(point.type == KnowledgeType.CANDIDATE) safe = false
                if (target != null && target.body != BodyState.SAVED) return@forEach
                val isMethod = point.type in setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP,KnowledgeType.CANDIDATE)
                if (preserveActive && (if (isMethod) next.methodLinks.any { it.itemId == c.itemId && it.methodId == id && it.active }
                        else next.knowledgeLinks.any { it.itemId == c.itemId && it.knowledgeId == id && it.role == LinkRole.INVOLVED && it.active })) return@forEach
                next = next.copy(items=next.items.map { item -> if(item.id != c.itemId) item else {
                    val labels = ((if(isMethod) item.methods else item.knowledge) + point.name).distinct()
                    require(labels.size <= 20) { "资料关联标签超过20项，请缩小本次关联范围" }
                    if(isMethod) item.copy(methods=labels) else item.copy(knowledge=labels)
                } })
                if(point.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP)) {
                    val old = next.methodLinks.find { it.itemId == c.itemId && it.methodId == id }
                    if(old?.userEdited == true && !old.active) safe = false
                    next = next.copy(methodLinks = next.methodLinks.filterNot { it.itemId == c.itemId && it.methodId == id } +
                        (old?.copy(active = true) ?: ItemMethodLink(c.itemId!!, id, origin = EvidenceOrigin.AI_INFERENCE)))
                } else {
                    val old=next.knowledgeLinks.find {it.itemId==c.itemId && it.knowledgeId==id && it.role==LinkRole.INVOLVED}
                    if(old?.userEdited==true && !old.active)safe=false
                    next = next.copy(knowledgeLinks = next.knowledgeLinks.filterNot {it.itemId==c.itemId && it.knowledgeId==id && it.role==LinkRole.INVOLVED} +
                        (old?.copy(active=true) ?: ItemKnowledgeLink(c.itemId!!, id, confidence = p.reply.confidence)))
                }
            } else {
                safe = false
                val id = ref(c.ref!!); val old = requireNotNull(original[id]) { "仅能修改既有节点" }
                require(c.expectedRevision == old.revision) { "节点前值版本冲突" }
                when(c.operation) {
                    KnowledgeOperation.UPDATE -> {
                        require(old.active) { "归档/合并节点需先显式恢复" }
                        val changed = draft(c.node!!, id, old)
                        val referencedAttempts = s.methodAttempts.any { a -> (a.performances + a.history.flatMap { it.before }).any { it.methodId == id } }
                        require(!referencedAttempts || changed.type in setOf(KnowledgeType.METHOD, KnowledgeType.METHOD_GROUP)) { "已有尝试的身份只能保留为具体方法或方法组" }
                        if(referencedAttempts && old.type != changed.type) warnings += "角色改变会改变原ID的评分含义；旧记录仍按原时间保留，归属须逐条修订。"
                        if(old.type == KnowledgeType.METHOD && changed.type == KnowledgeType.METHOD_GROUP) warnings += "「${old.name}」改为方法组后停止评分；旧尝试保留原ID和时间，子方法没有继承证据。"
                        next=KnowledgeLinks.retype(next,old,changed)
                        points[id] = changed
                    }
                    KnowledgeOperation.ARCHIVE -> {
                        val ids = mutableSetOf(id)
                        if(c.subtree) { var added = true; while(added) { added = false; points.values.forEach { n ->
                            if(n.id !in ids && (n.parentId in ids || n.crossParents.any { it in ids })) { ids += n.id; added = true }
                        }; require(ids.size <= MAX_NODES) { "归档影响超过200节点，请分批处理" } } }
                        ids.forEach { key -> val n = points.getValue(key); points[key] = n.copy(archived = true, revision = n.revision + 1) }
                        warnings += "从活动树移除${ids.size}个节点，保留资料、尝试和历史；交叉入口后代也包括在整批影响中。"
                    }
                    KnowledgeOperation.RESTORE -> {
                        require(old.archived && old.supersededBy.isEmpty()) { "仅能恢复普通归档，合并/替代节点需保留历史身份" }
                        points[id] = old.copy(archived = false, revision = old.revision + 1)
                        warnings += "恢复原身份及其旧证据；不会新增尝试或强化。"
                    }
                    KnowledgeOperation.MERGE -> {
                        val targetId = ref(c.target!!); val target = requireNotNull(points[targetId])
                        require(targetId != id && old.active && target.active && target.type == old.type) { "只能合并同类型的两个活动节点" }
                        next = merge(next.copy(knowledgePoints = points.values.toList()), id, targetId)
                        points.clear(); points.putAll(next.knowledgePoints.associateBy { it.id })
                        warnings += "合并保留原身份墓碑，尝试逐条修订并按原尝试ID去重；冲突会阻止整批应用。"
                    }
                    else -> error("不支持的结构操作")
                }
            }
        }
        // Batch-local parents and links resolve only to IDs allocated by this planner.
        points.values.filter { it.id in newIds.values }.forEach { n ->
            val parents = listOfNotNull(n.parentId) + n.crossParents
            if(parents.any { points[it]?.confidence == Confidence.PENDING || points[it]?.type == KnowledgeType.CANDIDATE }) safe = false
        }
        points.values.filter {n->n.active && original[n.id]?.let {it.name!=n.name || it.aliases!=n.aliases}==true}.forEach {n->
            require(points.values.none {other->other.id!=n.id && other.type==n.type && other.supersededBy.singleOrNull()!=n.id &&
                (other.aliases+other.name).any {normalize(it) in (n.aliases+n.name).map(::normalize)}}) { "改名/别名与另一身份冲突，请明确区分或合并" }
        }
        next = next.copy(knowledgePoints = points.values.toList())
        MethodCatalog.validate(next)
        val changedIds = (original.keys + points.keys).filter { original[it] != points[it] }.toSet()
        require(changedIds.size <= MAX_NODES) { "变更影响超过200节点，请缩小范围" }
        val heights = mutableMapOf<String, Int>()
        fun height(id: String): Int = heights[id] ?: (1 + (listOfNotNull(points.getValue(id).parentId) + points.getValue(id).crossParents).maxOfOrNull(::height).orZero()).also { heights[id] = it }
        val moved=changedIds.filter {id->original[id]?.let {old->old.parentId!=points[id]?.parentId || old.crossParents!=points[id]?.crossParents} ?: true}.toMutableSet()
        val children=points.values.flatMap {n->(listOfNotNull(n.parentId)+n.crossParents).map {it to n.id}}.groupBy({it.first},{it.second})
        val pending=java.util.ArrayDeque(moved)
        while(pending.isNotEmpty())children[pending.removeFirst()].orEmpty().forEach {if(moved.add(it))pending.add(it)}
        require((changedIds+moved).size<=MAX_NODES) { "移动影响超过200节点，请缩小范围" }
        require(p.taskId == null || changedIds.filter {it in original}.all {it in p.allowedNodeIds}) { "影响了未提供的节点，请扩大明确选择的子树范围" }
        require(p.taskId == null || moved.filter {it in original}.all {it in p.allowedNodeIds}) { "移动影响了范围外后代，请重新选择子树" }
        moved.forEach { require(height(it) <= MAX_DEPTH) { "新增/移动后的后代超过32层，请简化结构" } }
        // Renames follow IDs. Archived labels stay as historical text but never recreate a node.
        val knowledgeByItem=s.knowledgeLinks.groupBy {it.itemId};val methodsByItem=s.methodLinks.groupBy {it.itemId}
        if (!preserveActive || changedIds.isNotEmpty()) next = next.copy(items = next.items.map { item ->
            fun renamed(labels: List<String>, ids: Set<String>) = labels.map { label ->
                val old = original.values.singleOrNull { it.id in ids && Knowledge.matches(it, label) }
                old?.let { points[it.id]?.let { p -> if(p.supersededBy.size == 1) points[p.supersededBy.single()]?.name else p.name } } ?: label
            }.distinct()
            val ks = knowledgeByItem[item.id].orEmpty().map { it.knowledgeId }.toSet()
            val ms = methodsByItem[item.id].orEmpty().map { it.methodId }.toSet()
            item.copy(knowledge = renamed(item.knowledge, ks), methods = renamed(item.methods, ms), aiKnowledge = renamed(item.aiKnowledge, ks), aiMethods = renamed(item.aiMethods, ms))
        })
        val touched = changedIds + moved + p.reply.changes.filter { it.operation == KnowledgeOperation.LINK }.map { ref(it.ref!!) }
        if(moved.any {it !in changedIds})warnings += "移动同时改变${moved.count {it !in changedIds}}个后代的父路径；后代身份和证据不变。"
        val itemIds = (s.knowledgeLinks.filter { it.knowledgeId in touched }.map { it.itemId } + s.methodLinks.filter { it.methodId in touched }.map { it.itemId } +
            p.reply.changes.mapNotNull { it.itemId }).toSet()
        val attempts = s.methodAttempts.filter { a -> (a.performances + a.history.flatMap { it.before }).any { it.methodId in touched } }.map { it.id }.toSet()
        Validation.snapshot(next)
        return KnowledgeImpact(changedIds.mapNotNull(original::get), changedIds.mapNotNull(points::get), itemIds, attempts, safe, warnings, next)
    }
    private fun Int?.orZero() = this ?: 0
    private fun merge(s: Snapshot, source: String, target: String): Snapshot {
        val a = s.knowledgePoints.first { it.id == source }; val b = s.knowledgePoints.first { it.id == target }
        var next = if(a.type in setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP)) MethodCatalog.merge(s, source, target) else s
        // Preserve contradictory manually selected/removed links; do not silently choose one.
        require(s.methodLinks.filter { it.methodId in setOf(source, target) }.groupBy { it.itemId }.values.none { ls -> ls.map { it.active }.distinct().size > 1 }) { "两节点的资料关联冲突，请先明确保留/移除" }
        require(s.knowledgeLinks.filter {it.knowledgeId in setOf(source,target)}.groupBy {it.itemId to it.role}.values.none {ls->ls.map {it.active}.distinct().size>1}) { "两节点的知识关联状态冲突，请先核对" }
        next = next.copy(knowledgePoints = next.knowledgePoints.map { p -> when(p.id) {
            source -> p.copy(archived = true, supersededBy = listOf(target), revision = p.revision + 1)
            target -> p.copy(aliases = (b.aliases + a.name + a.aliases).filter { normalize(it) != normalize(b.name) }.distinctBy(::normalize), revision = p.revision + 1)
            else -> p.copy(parentId = if(p.parentId == source) target else p.parentId,
                crossParents = p.crossParents.map { if(it == source) target else it }.distinct().filter { it != (if(p.parentId == source) target else p.parentId) })
        } }, knowledgeLinks = next.knowledgeLinks.map { if(it.knowledgeId == source) it.copy(knowledgeId = target) else it }.sortedByDescending { it.userEdited }.distinctBy { Triple(it.itemId,it.knowledgeId,it.role) },
            methodLinks = next.methodLinks.map { if(it.methodId == source) it.copy(methodId = target) else it }.sortedByDescending { it.userEdited }.distinctBy { it.itemId to it.methodId })
        MethodCatalog.validate(next)
        return next
    }
    fun apply(s: Snapshot, id: String, userConfirmed: Boolean = false, preserveActive: Boolean = false): Snapshot {
        val p = s.knowledgeProposals.first { it.id == id }
        if(p.state == ProposalState.APPLIED) return s
        require(p.state == ProposalState.PENDING) { "此提案已拒绝或失效" }
        require(!IntakeDirectory.waiting(s, p)) { "待相应题保存，整批目录尚未写入" }
        s.receipts.singleOrNull { p.taskId != null && it.taskId == p.taskId }?.let { require(it.directoryAllowed && !ReviewLinks.denied(s, it, p)) { "当次目录权限已撤回或关联已明确否定" } }
        val impact = preview(s, p, preserveActive)
        require(userConfirmed || impact.safe && (p.automatic && s.preferences.autoAnalysis && s.preferences.autoConsent ||
            !p.automatic && s.tasks.any { it.id == p.taskId && it.kind == TaskKind.ORGANIZE })) { "此变更须预览整批影响并由用户确认" }
        val changedIds = impact.after.map { it.id }.toSet()
        val candidate = impact.candidate.copy(preferences=if(impact.before.isEmpty())impact.candidate.preferences else impact.candidate.preferences.copy(
            contextEpoch=maxOf(now(),impact.candidate.preferences.contextEpoch+1)),knowledgePoints = impact.candidate.knowledgePoints.map { n ->
            if(n.id in changedIds && userConfirmed) n.copy(userEdited = true, confidence = Confidence.CONFIRMED) else n
        })
        val next = CatalogState.changed(s, candidate)
        return next.copy(knowledgeProposals = next.knowledgeProposals.map { if(it.id == id) it.copy(state = ProposalState.APPLIED, decidedAt = now(), result = if(userConfirmed) "用户确认后已原子应用" else "已授权的清晰新增已自动应用") else it },
            knowledgeHistory = next.knowledgeHistory + KnowledgeRevision(proposalId = id, revision = next.catalogRevision, before = impact.before,
                after = next.knowledgePoints.filter { it.id in changedIds }, itemCount = impact.itemIds.size, attemptCount = impact.attemptIds.size, userConfirmed = userConfirmed, reason = p.request.take(1000)))
    }
    fun reject(s: Snapshot, id: String): Snapshot = s.copy(knowledgeProposals = s.knowledgeProposals.map { p ->
        if(p.id == id && p.state == ProposalState.PENDING) p.copy(state = ProposalState.REJECTED, decidedAt = now(), result = "用户拒绝；没有修改结构") else p
    })
    fun validateStored(s: Snapshot) {
        val uuid=Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
        require(s.knowledgeProposals.all {p->uuid.matches(p.id) && p.allowedNodeIds.distinct().size==p.allowedNodeIds.size && p.allowedNodeIds.all {uuid.matches(it)} &&
            p.sources.map {it.itemId}.distinct().size==p.sources.size && p.sources.all {uuid.matches(it.itemId) && it.inputVersion>=1 && it.digest.matches(Regex("[a-f0-9]{64}"))}})
        require(s.knowledgeHistory.all {uuid.matches(it.id) && uuid.matches(it.proposalId) && it.time>=0 && it.revision>=0 && it.itemCount>=0 && it.attemptCount>=0})
        require(s.catalogRevision >= 0 && s.knowledgeProposals.size <= 20000 && s.knowledgeHistory.size <= 20000)
        require(s.knowledgeProposals.map { it.id }.distinct().size == s.knowledgeProposals.size && s.knowledgeHistory.map { it.id }.distinct().size == s.knowledgeHistory.size)
        s.knowledgeProposals.forEach { p -> validateReply(p.reply); require(p.request.length <= 6000 && p.sources.size <= 8 && p.allowedNodeIds.size <= MAX_NODES && p.result.length <= 2000 && p.revision >= 0)
            require(p.agreedImpact == null || uuid.matches(p.agreedImpact))
            require(p.cleanupIds.size<=MAX_NODES && p.cleanupIds.distinct().size==p.cleanupIds.size && p.cleanupIds.all {uuid.matches(it)})
            require(p.cleanupIds.isEmpty() || p.taskId==null && !p.automatic && p.reply.changes.all {it.operation==KnowledgeOperation.ARCHIVE})
        }
        require(s.knowledgeHistory.all { it.before.size <= MAX_NODES && it.after.size <= MAX_NODES && it.reason.length <= 1000 })
    }
}
