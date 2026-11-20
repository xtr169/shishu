package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable data class ItemMethodLink(val itemId: String, val methodId: String, val userEdited: Boolean = false,
    val origin: EvidenceOrigin = EvidenceOrigin.LEGACY, val active: Boolean = true)

/** Content vocabulary, never synthetic learning data. IDs do not depend on mutable names or paths. */
object MethodCatalog {
    fun id(key: String) = Dialogues.stable("shishu:method-catalog:$key")
    fun context(s: Snapshot): String = codec.encodeToString(s.knowledgePoints.filter { it.type in setOf(KnowledgeType.METHOD,KnowledgeType.CANDIDATE) && it.active }
        .map { mapOf("id" to it.id,"name" to it.name,"aliases" to it.aliases.joinToString("、"),"type" to it.type.name,"conditions" to it.conditions.take(500)) })
    fun resolve(points: List<KnowledgePoint>, label: String): KnowledgePoint? {
        val candidates = points.filter { it.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP) }
        val named = candidates.filter { p -> (p.aliases + p.name).any { normalize(it) == normalize(label) } }
        var found = candidates.firstOrNull { it.id == label } ?: named.filter { it.supersededBy.isEmpty() }.singleOrNull() ?: named.singleOrNull() ?: return null
        val seen = mutableSetOf<String>()
        while(found.supersededBy.isNotEmpty()) {
            if(!seen.add(found.id) || found.supersededBy.size != 1) return null // a split needs explicit attribution
            found = candidates.firstOrNull { it.id == found.supersededBy.single() } ?: return null
        }
        return found.takeIf { it.active }
    }
    fun sync(s: Snapshot, itemId: String, origin: EvidenceOrigin): Snapshot {
        val points = s.knowledgePoints.toMutableList()
        val manual = s.methodLinks.filter { it.itemId == itemId && (it.userEdited || points.any { p -> p.id == it.methodId && !p.active }) }
        val links = s.item(itemId).methods.flatMap { label ->
            val resolved = resolve(points, label)
            if (resolved == null && points.any { Knowledge.matches(it, label) }) return@flatMap s.methodLinks.filter {link ->
                link.itemId==itemId && points.any {it.id==link.methodId && Knowledge.matches(it,label)}
            }
            val p = resolved ?: KnowledgePoint(id = id("candidate:${normalize(label)}"), name = label.trim(), type = KnowledgeType.CANDIDATE,
                source = "资料中的方法标签；请核对具体步骤和条件后再确认为方法").also { points += it }
            listOf(ItemMethodLink(itemId, p.id, origin = origin))
        }
        fun canonical(labels: List<String>) = labels.map { resolve(points,it)?.name ?: it }.distinct()
        return CatalogState.changed(s, s.copy(knowledgePoints = points, methodLinks = s.methodLinks.filterNot { it.itemId == itemId } + (manual + links).distinctBy { it.methodId },
            items = s.items.map { if(it.id == itemId) it.copy(methods = canonical(it.methods), aiMethods = canonical(it.aiMethods)) else it }))
    }
    fun link(s: Snapshot, itemId: String, methodId: String, selected: Boolean): Snapshot {
        s.item(itemId); require(s.knowledgePoints.any { it.id == methodId && (it.active || !selected) && it.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP) })
        return s.copy(methodLinks = s.methodLinks.filterNot { it.itemId == itemId && it.methodId == methodId } +
            listOf(ItemMethodLink(itemId, methodId, true, EvidenceOrigin.USER_CORRECTION, selected)))
    }
    fun migrate(s: Snapshot): Snapshot {
        var next = s.copy(schema = 6)
        // Only actual legacy labels create nodes, never an empty vocabulary.
        next.items.forEach { next = Knowledge.sync(next, it.id, EvidenceOrigin.LEGACY) }
        return next
    }
    fun validate(s: Snapshot) {
        val byId = s.knowledgePoints.associateBy { it.id }
        val itemIds = s.items.map { it.id }.toSet()
        s.knowledgePoints.forEach { p ->
            require(p.crossParents.size <= 12 && p.crossParents.distinct().size == p.crossParents.size && p.parentId !in p.crossParents) { "交叉入口重复或过多" }
            val parents = listOfNotNull(p.parentId) + p.crossParents
            require(p.type != KnowledgeType.DOMAIN || parents.isEmpty()) { "领域必须是根节点" }
            require(parents.all { parent -> byId[parent]?.let { it.type in setOf(KnowledgeType.DOMAIN, KnowledgeType.TOPIC, KnowledgeType.CONCEPT, KnowledgeType.METHOD_GROUP) && (!p.active || it.active) } == true }) { "父目录不存在、已归档或不是组织节点；方法须先确认为方法组" }
            require(p.supersededBy.size <= 12 && p.supersededBy.all { it != p.id && byId[it] != null }) { "拆并目标无效" }
        }
        fun checkGraph(edges: (KnowledgePoint) -> List<String>) {
            val heights = mutableMapOf<String,Int>(); val path = mutableSetOf<String>()
            fun height(id: String): Int {
                heights[id]?.let { return it }
                require(path.size < 100 && path.add(id)) { "目录/交叉入口/拆并关系存在循环或过深" }
                val p = requireNotNull(byId[id]) { "目录引用不存在" }
                val result = 1 + (edges(p).maxOfOrNull { height(it) } ?: 0)
                path.remove(id); require(result < 100) { "目录层级过深" }; heights[id] = result
                return result
            }
            byId.keys.forEach { height(it) }
        }
        checkGraph { listOfNotNull(it.parentId) + it.crossParents }
        checkGraph { it.supersededBy }
        checkGraph { listOfNotNull(it.parentId) + it.crossParents + it.supersededBy }
        require(s.methodLinks.size <= 80000 && s.methodLinks.distinctBy { it.itemId to it.methodId }.size == s.methodLinks.size && s.methodLinks.all { l ->
            l.itemId in itemIds && byId[l.methodId]?.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP) }) { "方法关联无效" }
    }
    /** Retire identity; preserve old evidence on the original node until individually reassigned. No evidence cloning. */
    fun split(s: Snapshot, id: String, children: List<KnowledgePoint>): Snapshot {
        val old = s.knowledgePoints.first { it.id == id }; require(old.type == KnowledgeType.METHOD && children.size in 2..12)
        require(children.all { it.type == KnowledgeType.METHOD && s.knowledgePoints.none { p -> p.id == it.id } })
        var next = s
        children.forEach { next = Knowledge.edit(next, it) }
        return next.copy(knowledgePoints = next.knowledgePoints.map { if(it.id == id) it.copy(supersededBy = children.map { c -> c.id }) else it })
    }
    fun merge(s: Snapshot, source: String, target: String): Snapshot {
        require(source != target && listOf(source,target).all { id -> s.knowledgePoints.any { it.id == id && it.type in setOf(KnowledgeType.METHOD,KnowledgeType.METHOD_GROUP) && it.active } })
        require(s.knowledgePoints.first {it.id==source}.type == s.knowledgePoints.first {it.id==target}.type)
        val original = s.knowledgePoints.first { it.id == source }
        var next = s.copy(knowledgePoints = s.knowledgePoints.map { when(it.id) {
            source -> it.copy(supersededBy = listOf(target))
            target -> it.copy(aliases = (it.aliases + original.name + original.aliases).filter { alias -> normalize(alias) != normalize(it.name) }.distinctBy(::normalize))
            else -> it
        } },
            methodLinks = s.methodLinks.map { if(it.methodId == source) it.copy(methodId = target) else it }.distinctBy { it.itemId to it.methodId })
        s.methodAttempts.filter { a -> a.performances.any { it.methodId == source } && !a.excluded }.forEach { a ->
            // Conflicting observations require a manual decision; don't turn one attempt into two samples.
            val moved = a.performances.map { if(it.methodId == source) it.copy(methodId = target) else it }
            require(moved.groupBy { it.methodId }.values.all { it.distinct().size == 1 }) { "同次尝试的两个方法表现冲突，请先逐条修订" }
            next = MethodLearning.revise(next, a.id, moved.distinctBy { it.methodId }, "用户合并方法，保留同次尝试与原时间",groupMerge=original.type==KnowledgeType.METHOD_GROUP)
        }
        return next
    }
}
