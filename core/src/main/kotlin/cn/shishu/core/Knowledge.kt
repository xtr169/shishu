package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonNames

@OptIn(ExperimentalSerializationApi::class)
@Serializable enum class ItemCollection(val label: String, val defaultReason: String) {
    WRONG("错题", "不会"), @JsonNames("CLASSROOM") NOTE("笔记", "笔记"), SAVED("收藏", "收藏")
}
@Serializable enum class EvidenceOrigin { SELF_REPORT, AI_INFERENCE, OBSERVED, USER_CORRECTION, LEGACY }
@Serializable enum class Confidence { PENDING, SUPPORTED, CONFIRMED }
@Serializable enum class LinkRole { INVOLVED, EVALUATED }
@Serializable enum class TopicState { INSUFFICIENT, CONSOLIDATE, IMPROVING, REPEATEDLY_VERIFIED }
@Serializable enum class KnowledgeType { DOMAIN, TOPIC, CONCEPT, METHOD, CANDIDATE, METHOD_GROUP }
@Serializable data class KnowledgePoint(
    val id: String = newId(), val name: String, val chapter: String = "待归类", val parentId: String? = null,
    val aliases: List<String> = emptyList(), val concept: String = "", val conditions: String = "",
    val methods: String = "", val pitfalls: String = "", val source: String = "用户资料标签",
    val confidence: Confidence = Confidence.PENDING, val userEdited: Boolean = false,
    val type: KnowledgeType = KnowledgeType.CONCEPT, val crossParents: List<String> = emptyList(),
    val supersededBy: List<String> = emptyList(),
    val archived: Boolean = false, val revision: Long = 1,
)
@Serializable data class ItemKnowledgeLink(
    val itemId: String, val knowledgeId: String, val role: LinkRole = LinkRole.INVOLVED,
    val origin: EvidenceOrigin = EvidenceOrigin.AI_INFERENCE, val confidence: Confidence = Confidence.PENDING,
    val userEdited: Boolean = false, val active: Boolean = true,
)
@Serializable data class TopicAssessment(
    val knowledgeId: String, val state: TopicState, val evidenceIds: List<String>, val sampleCount: Int,
    val independentCount: Int, val latestVerification: Long?, val reason: String, val recentChange: String,
)

object Knowledge {
    /** Exact names/declared aliases only. No fuzzy merging of distinct concepts. */
    fun resolve(points: List<KnowledgePoint>, label: String): KnowledgePoint? {
        val candidates = points.filter { it.type !in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE, KnowledgeType.METHOD_GROUP) }
        val named=candidates.filter {matches(it,label)}
        var p=candidates.firstOrNull {it.id==label} ?: named.filter {it.active}.singleOrNull() ?: named.singleOrNull() ?: return null
        val seen=mutableSetOf<String>()
        while(p.supersededBy.isNotEmpty()) {
            if(!seen.add(p.id) || p.supersededBy.size!=1)return null
            p=candidates.firstOrNull {it.id==p.supersededBy.single()} ?: return null
        }
        return p.takeIf {it.active}
    }
    fun matches(p: KnowledgePoint, label: String) = p.id == label || (p.aliases + p.name).any { normalize(it) == normalize(label) }
    fun sync(s: Snapshot, itemId: String, origin: EvidenceOrigin = EvidenceOrigin.AI_INFERENCE): Snapshot {
        val item = s.item(itemId)
        val points = s.knowledgePoints.toMutableList()
        val involved = item.knowledge.flatMap { label ->
            val found = resolve(points, label)
            // A tombstone or ambiguous exact name is never an invitation to create another identity.
            if (found == null && points.any { matches(it, label) }) return@flatMap s.knowledgeLinks.filter { link ->
                link.itemId == itemId && link.role == LinkRole.INVOLVED && points.any {it.id==link.knowledgeId && matches(it,label)}
            } // Existing ID associations remain authoritative when a label cannot choose one identity.
            val point = found ?: KnowledgePoint(id = Dialogues.stable("shishu:personal-knowledge:${normalize(label)}"), name = label.trim()).also { points += it }
            val old = s.knowledgeLinks.firstOrNull { it.itemId == itemId && it.knowledgeId == point.id && it.role == LinkRole.INVOLVED }
            listOf(old ?: ItemKnowledgeLink(itemId, point.id, origin = origin, confidence = if (origin == EvidenceOrigin.USER_CORRECTION) Confidence.CONFIRMED else Confidence.PENDING,
                userEdited = origin == EvidenceOrigin.USER_CORRECTION))
        }.distinctBy { it.knowledgeId }
        val historical = s.knowledgeLinks.filter { it.itemId == itemId && (it.userEdited && !it.active || points.any { p -> p.id == it.knowledgeId && !p.active }) }
        val next = MethodCatalog.sync(s.copy(knowledgePoints = points, knowledgeLinks =
            (s.knowledgeLinks.filterNot { it.itemId == itemId && it.role == LinkRole.INVOLVED } + historical + involved)
                .distinctBy { Triple(it.itemId, it.knowledgeId, it.role) }), itemId, origin)
        return CatalogState.changed(s, next)
    }
    fun refreshEvaluated(s: Snapshot): Snapshot {
        val links = if (!s.preferences.memoryEnabled) emptyList() else s.evidenceEvents().flatMap { e -> e.topicIds.map { id -> ItemKnowledgeLink(e.itemId, id, LinkRole.EVALUATED, e.origin,
            if (e.origin == EvidenceOrigin.USER_CORRECTION) Confidence.CONFIRMED else Confidence.SUPPORTED, e.origin == EvidenceOrigin.USER_CORRECTION) } }
            .distinctBy { it.itemId to it.knowledgeId }
        return s.copy(knowledgeLinks = s.knowledgeLinks.filter { it.role == LinkRole.INVOLVED } + links)
    }
    fun linked(s: Snapshot, id: String): List<Item> = s.items.filter { !it.archived && s.knowledgeLinks.any { l -> l.itemId == it.id && l.knowledgeId == id && l.active } }
    fun forItem(s: Snapshot, id: String): List<KnowledgePoint> = s.knowledgePoints.filter { p -> s.knowledgeLinks.any { it.itemId == id && it.knowledgeId == p.id && it.active } }
    fun edit(s: Snapshot, point: KnowledgePoint): Snapshot {
        require(point.name.isNotBlank() && point.name.length <= 60) { "知识名称需为 1–60 字" }
        val names = (point.aliases + point.name).map(::normalize)
        require(names.distinct().size == names.size && (!point.active || s.knowledgePoints.filterNot { it.id == point.id || !it.active }.filter { it.type == point.type || it.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE) && point.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE) }.none { other ->
            (other.aliases + other.name).any { normalize(it) in names }
        })) { "知识名称或别名重复，请先修改关联后合并" }
        val previous = s.knowledgePoints.find { it.id == point.id }
        require(previous == null || previous.type == point.type || previous.type == KnowledgeType.CANDIDATE && point.type in setOf(KnowledgeType.METHOD, KnowledgeType.CONCEPT)) { "已有节点类型不能重写历史；候选可核对为方法或概念" }
        if(point.type == KnowledgeType.METHOD && (previous == null || previous.type != point.type)) KnowledgeChanges.requireMethodContent(point.conditions,point.methods)
        val edited = point.copy(userEdited = true, revision = (previous?.revision ?: 0) + 1)
        val next = s.copy(knowledgePoints = s.knowledgePoints.filterNot { it.id == point.id } + edited,
            items = s.items.map { item ->
                fun rename(labels: List<String>) = labels.map { if(previous != null && (it == previous.id || normalize(it) in (previous.aliases+previous.name).map(::normalize))) edited.name else it }.distinct()
                val knowledgeLinked = s.knowledgeLinks.any { it.itemId == item.id && it.knowledgeId == point.id }
                val methodLinked = s.methodLinks.any { it.itemId == item.id && it.methodId == point.id }
                item.copy(knowledge = if(knowledgeLinked) rename(item.knowledge) else item.knowledge,
                    methods = if(methodLinked) rename(item.methods) else item.methods, aiMethods = if(methodLinked) rename(item.aiMethods) else item.aiMethods)
            })
        val typed = if(previous==null) next else KnowledgeLinks.retype(next,previous,edited)
        MethodCatalog.validate(typed)
        return CatalogState.changed(s, typed.copy(preferences = typed.preferences.copy(contextEpoch = maxOf(now(), typed.preferences.contextEpoch + 1))))
    }
}

object Migrations {
    fun upgrade(original: Snapshot): Snapshot {
        val s = if (original.masteryVersion == 1) original.copy(masteryVersion = Mastery.VERSION) else original
        require(s.schema in 1..7) { "不支持的数据版本 ${s.schema}，请先升级应用" }
        if (s.schema == 7) return s
        val old = if (s.schema >= 5) s else MethodCatalog.migrate(upgradeLegacy(s))
        return old.copy(schema = 7, tasks = old.tasks.map { task ->
            if (task.automatic && task.kind == TaskKind.ORGANIZE && task.stage == TaskStage.REQUEST && task.status in TaskQueue.runnable + setOf(TaskStatus.RUNNING,TaskStatus.WAITING_CONFIG,TaskStatus.WAITING_CAPTURE))
                task.copy(status=TaskStatus.PAUSED,lease="",captureResumeStatus=null,error="旧版没有当次提交回执；未补发。明确重试可能产生用量") else task
        })
    }
    private fun upgradeLegacy(s: Snapshot): Snapshot {
        if (s.schema >= 3) return s.copy(schema = 4)
        if (s.schema == 2) return s.copy(schema = 4,
            items = s.items.map { item ->
                if (item.originalText.isBlank() && s.analyses.any { it.itemId == item.id } && s.links.any { it.itemId == item.id })
                    // Legacy analysis never recorded title provenance. A user may have named an image-only item.
                    // Preserve that title rather than authorizing the next analysis to overwrite it.
                    item.copy(aiFilledText = item.text.isNotBlank()) else item
            }, links = combineImageLinks(s.links).groupBy { it.itemId }.values.flatMap { links -> links.mapIndexed { index, link -> link.copy(order = index) } })

        var next = s.copy(schema = 4, items = s.items.map { item -> item.copy(collection = when {
            item.kind == ItemKind.NOTE -> ItemCollection.NOTE
            item.reason == "不会" -> ItemCollection.WRONG
            item.reason == "课堂重点" || item.source == "课堂重点" -> ItemCollection.NOTE
            else -> ItemCollection.SAVED
        }) }, events = s.events.map { it.copy(origin = EvidenceOrigin.LEGACY) })
        next.items.forEach { next = Knowledge.sync(next, it.id, EvidenceOrigin.LEGACY) }
        return next.copy(links = combineImageLinks(next.links))
    }
}

val KnowledgePoint.active: Boolean get() = !archived && supersededBy.isEmpty()
val KnowledgePoint.scorable: Boolean get() = active && type == KnowledgeType.METHOD
