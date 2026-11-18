package cn.shishu.core

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable enum class ItemCollection { WRONG, CLASSROOM, NOTE, SAVED }
@Serializable enum class EvidenceOrigin { SELF_REPORT, AI_INFERENCE, OBSERVED, USER_CORRECTION, LEGACY }
@Serializable enum class Confidence { PENDING, SUPPORTED, CONFIRMED }
@Serializable enum class LinkRole { INVOLVED, EVALUATED }
@Serializable enum class TopicState { INSUFFICIENT, CONSOLIDATE, IMPROVING, REPEATEDLY_VERIFIED }
@Serializable enum class KnowledgeType { DOMAIN, TOPIC, CONCEPT, METHOD, CANDIDATE }
@Serializable data class KnowledgePoint(
    val id: String = newId(), val name: String, val chapter: String = "待归类", val parentId: String? = null,
    val aliases: List<String> = emptyList(), val concept: String = "", val conditions: String = "",
    val methods: String = "", val pitfalls: String = "", val source: String = "用户资料标签",
    val confidence: Confidence = Confidence.PENDING, val userEdited: Boolean = false,
    val type: KnowledgeType = KnowledgeType.CONCEPT, val crossParents: List<String> = emptyList(),
    val supersededBy: List<String> = emptyList(),
)
@Serializable data class ItemKnowledgeLink(
    val itemId: String, val knowledgeId: String, val role: LinkRole = LinkRole.INVOLVED,
    val origin: EvidenceOrigin = EvidenceOrigin.AI_INFERENCE, val confidence: Confidence = Confidence.PENDING,
    val userEdited: Boolean = false,
)
@Serializable data class TopicAssessment(
    val knowledgeId: String, val state: TopicState, val evidenceIds: List<String>, val sampleCount: Int,
    val independentCount: Int, val latestVerification: Long?, val reason: String, val recentChange: String,
)

object Knowledge {
    private fun seed(name: String, chapter: String, vararg aliases: String) = KnowledgePoint(
        id = UUID.nameUUIDFromBytes("shishu:knowledge:$name".toByteArray(Charsets.UTF_8)).toString(),
        name = name, chapter = chapter, aliases = aliases.toList(), source = "高中章节索引（非教材正文）", confidence = Confidence.CONFIRMED)
    val seeds = listOf(seed("导数与导函数", "函数与导数", "导数", "导函数"), seed("函数单调性", "函数与导数", "单调性"),
        seed("函数零点", "函数与导数", "零点"), seed("导数与极值", "函数与导数", "函数极值"),
        seed("等差数列", "数列"), seed("等比数列", "数列"), seed("椭圆", "圆锥曲线"), seed("双曲线", "圆锥曲线"),
        seed("抛物线", "圆锥曲线"), seed("三角恒等变换", "三角函数"), seed("条件概率", "概率与统计"), seed("空间向量", "立体几何"))

    /** Exact names/declared aliases only. No fuzzy merging of distinct concepts. */
    fun resolve(points: List<KnowledgePoint>, label: String): KnowledgePoint? = points.firstOrNull { p ->
        (p.aliases + p.name).any { normalize(it) == normalize(label) }
    }
    fun sync(s: Snapshot, itemId: String, origin: EvidenceOrigin = EvidenceOrigin.AI_INFERENCE): Snapshot {
        val item = s.item(itemId)
        val points = s.knowledgePoints.toMutableList()
        val involved = item.knowledge.map { label ->
            val point = resolve(points, label) ?: (resolve(seeds, label) ?: KnowledgePoint(name = label.trim())).also { points += it }
            val old = s.knowledgeLinks.firstOrNull { it.itemId == itemId && it.knowledgeId == point.id && it.role == LinkRole.INVOLVED }
            old ?: ItemKnowledgeLink(itemId, point.id, origin = origin, confidence = if (origin == EvidenceOrigin.USER_CORRECTION) Confidence.CONFIRMED else Confidence.PENDING,
                userEdited = origin == EvidenceOrigin.USER_CORRECTION)
        }.distinctBy { it.knowledgeId }
        return MethodCatalog.sync(s.copy(knowledgePoints = points, knowledgeLinks = s.knowledgeLinks.filterNot { it.itemId == itemId && it.role == LinkRole.INVOLVED } + involved), itemId, origin)
    }
    fun refreshEvaluated(s: Snapshot): Snapshot {
        val links = if (!s.preferences.memoryEnabled) emptyList() else s.evidenceEvents().flatMap { e -> e.topicIds.map { id -> ItemKnowledgeLink(e.itemId, id, LinkRole.EVALUATED, e.origin,
            if (e.origin == EvidenceOrigin.USER_CORRECTION) Confidence.CONFIRMED else Confidence.SUPPORTED, e.origin == EvidenceOrigin.USER_CORRECTION) } }
            .distinctBy { it.itemId to it.knowledgeId }
        return s.copy(knowledgeLinks = s.knowledgeLinks.filter { it.role == LinkRole.INVOLVED } + links)
    }
    fun linked(s: Snapshot, id: String): List<Item> = s.items.filter { !it.archived && s.knowledgeLinks.any { l -> l.itemId == it.id && l.knowledgeId == id } }
    fun forItem(s: Snapshot, id: String): List<KnowledgePoint> = s.knowledgePoints.filter { p -> s.knowledgeLinks.any { it.itemId == id && it.knowledgeId == p.id } }
    fun edit(s: Snapshot, point: KnowledgePoint): Snapshot {
        require(point.name.isNotBlank() && point.name.length <= 60) { "知识名称需为 1–60 字" }
        val names = (point.aliases + point.name).map(::normalize)
        require(names.distinct().size == names.size && (point.supersededBy.isNotEmpty() || s.knowledgePoints.filterNot { it.id == point.id || it.supersededBy.isNotEmpty() }.filter { it.type == point.type || it.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE) && point.type in setOf(KnowledgeType.METHOD, KnowledgeType.CANDIDATE) }.none { other ->
            (other.aliases + other.name).any { normalize(it) in names }
        })) { "知识名称或别名重复，请先修改关联后合并" }
        val previous = s.knowledgePoints.find { it.id == point.id }
        require(previous == null || previous.type == point.type || previous.type == KnowledgeType.CANDIDATE && point.type in setOf(KnowledgeType.METHOD, KnowledgeType.CONCEPT)) { "已有节点类型不能重写历史；候选可核对为方法或概念" }
        val edited = point.copy(userEdited = true)
        val next = s.copy(knowledgePoints = s.knowledgePoints.filterNot { it.id == point.id } + edited,
            items = s.items.map { item ->
                fun rename(labels: List<String>) = labels.map { if(previous != null && (it == previous.id || normalize(it) in (previous.aliases+previous.name).map(::normalize))) edited.name else it }.distinct()
                val knowledgeLinked = s.knowledgeLinks.any { it.itemId == item.id && it.knowledgeId == point.id }
                val methodLinked = s.methodLinks.any { it.itemId == item.id && it.methodId == point.id }
                item.copy(knowledge = if(knowledgeLinked) rename(item.knowledge) else item.knowledge,
                    methods = if(methodLinked) rename(item.methods) else item.methods, aiMethods = if(methodLinked) rename(item.aiMethods) else item.aiMethods)
            })
        MethodCatalog.validate(next)
        return next.copy(preferences = next.preferences.copy(contextEpoch = maxOf(now(), next.preferences.contextEpoch + 1)))
    }
}

object Migrations {
    fun upgrade(s: Snapshot): Snapshot {
        require(s.schema in 1..5) { "不支持的数据版本 ${s.schema}，请先升级应用" }
        if (s.schema == 5) return s
        return MethodCatalog.migrate(upgradeLegacy(s))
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
            item.reason == "课堂重点" || item.source == "课堂重点" -> ItemCollection.CLASSROOM
            else -> ItemCollection.SAVED
        }) }, events = s.events.map { it.copy(origin = EvidenceOrigin.LEGACY) })
        next.items.forEach { next = Knowledge.sync(next, it.id, EvidenceOrigin.LEGACY) }
        return next.copy(links = combineImageLinks(next.links))
    }
}
