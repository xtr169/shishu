package cn.shishu.core

internal fun Item.sampleIdentity(hashes: List<String>): String = when {
    hashes.isNotEmpty() && sourceIds.isEmpty() -> "images:" + hashes.distinct().sorted().joinToString()
    text.isNotBlank() -> "text:" + normalize(text).replace(Regex("\\s+"), "")
    else -> "item:$id"
}

/** One bounded, replaceable generation. Never retains message bodies or task artifacts. Build off the UI thread. */
data class LibraryInputs(
    val items: List<Item>, val media: List<Media>, val links: List<ItemMedia>,
    val events: List<LearningEvent>, val analyses: List<ItemAnalysis>,
    val points: List<KnowledgePoint>, val knowledgeLinks: List<ItemKnowledgeLink>,
    val memoryEnabled: Boolean, val suppressed: Set<String>, val methodLinks: List<ItemMethodLink> = emptyList(), val numbers: Map<String,String> = emptyMap(),
) {
    constructor(s: Snapshot) : this(s.items, s.media, s.links, s.events, s.analyses, s.knowledgePoints,
        s.knowledgeLinks, s.preferences.memoryEnabled, s.preferences.suppressedEventIds, s.methodLinks, s.receipts.flatMap { it.targets }.filter { it.body == BodyState.SAVED && it.printedNumber != null }.associate { it.itemId to "第${it.printedNumber}题" })
    fun snapshot() = Snapshot(items = items, media = media, links = links, events = events, analyses = analyses,
        knowledgePoints = points, knowledgeLinks = knowledgeLinks, methodLinks = methodLinks,
        preferences = Preferences(memoryEnabled = memoryEnabled, suppressedEventIds = suppressed))
}

data class ItemRow(val item: Item, val thumbnail: Media?, val points: List<KnowledgePoint>,
    val state: LearningState, val analysis: ItemAnalysis?, val searchText: String, val knowledgeText: String, val methods: String)
data class LibraryProjection(val index: LibraryIndex, val intakes: Map<String, IntakeView>, val recent: List<Item>, val children: Map<String,IntakeTarget>)

class LibraryProjector {
    private var inputs: LibraryInputs? = null
    private var projection: LibraryProjection? = null
    private var intakeKey: List<Any>? = null
    var builds = 0; private set
    fun update(s: Snapshot): LibraryProjection {
        val next = LibraryInputs(s)
        val index = if (next == inputs) projection!!.index else LibraryIndex(next).also { inputs = next; builds++ }
        val key = listOf(s.items, s.receipts, s.captures, s.pendingImages, s.tasks.filter { it.kind == TaskKind.ORGANIZE }.map { listOf(it.id,it.status,it.stage,it.generation,it.possiblySent,it.attempts) },s.knowledgeProposals.map { Triple(it.id,it.state,it.needsDecision) })
        if(projection?.index === index && key == intakeKey) return projection!!
        intakeKey = key
        val children = s.receipts.flatMap { receipt -> receipt.targets.filter { it.itemId != receipt.sourceId } }.associateBy { it.itemId }
        val recent = s.items.filter { !it.archived && it.id !in children && it.sourceProblemIndex==null }.sortedByDescending { it.createdAt }.take(8)
        return LibraryProjection(index,IntakeProjector.all(s),recent,children).also { projection = it }
    }
}

class LibraryIndex(val inputs: LibraryInputs) {
    val items = inputs.items.associateBy { it.id }
    val media = inputs.media.associateBy { it.id }
    val links = inputs.links.groupBy { it.itemId }
    val points = inputs.points.associateBy { it.id }
    private val topicLinks = inputs.knowledgeLinks.filter {it.active}.groupBy { it.itemId }
    private val methodLinks = inputs.methodLinks.filter { it.active }.groupBy { it.itemId }
    private val acceptedAnalyses = inputs.analyses.filter { it.confidence != Confidence.PENDING && (it.sourceItemId == null || items[it.sourceItemId]?.inputVersion == it.sourceVersion) }.map { it.id }.toHashSet()
    val evidence = inputs.events.filter { e -> !e.excluded && e.id !in inputs.suppressed &&
        items[e.itemId]?.let { !it.archived && (e.inputVersion == null || e.inputVersion == it.inputVersion) } == true &&
        (e.analysisId == null || e.analysisId in acceptedAnalyses) }
    val eventsByItem = evidence.groupBy { it.itemId }
    val eventsByTopic = if (inputs.memoryEnabled) evidence.flatMap { e -> e.topicIds.map { it to e } }.groupBy({ it.first }, { it.second }) else emptyMap()
    private val currentAnalyses = inputs.analyses.filter { it.inputVersion == items[it.itemId]?.inputVersion && (it.sourceItemId == null || items[it.sourceItemId]?.inputVersion == it.sourceVersion) }.associateBy { it.itemId }
    val sampleKeys = items.mapValues { (id, item) ->
        item.sampleIdentity(links[id].orEmpty().mapNotNull { media[it.mediaId]?.sha256 })
    }
    val assessments = inputs.points.associate { it.id to Assessments.fromEvidence(it.id, eventsByTopic[it.id].orEmpty(), sampleKeys) }
    val rows = inputs.items.associate { item ->
        val linked = topicLinks[item.id].orEmpty().mapNotNull { points[it.knowledgeId]?.takeIf {p->p.active} }.distinctBy { it.id }
        val linkedMethods = methodLinks[item.id].orEmpty().mapNotNull { points[it.methodId]?.takeIf {p->p.active} }
        val ancestors = mutableSetOf<String>()
        fun parents(p: KnowledgePoint) { (listOfNotNull(p.parentId) + p.crossParents).forEach { id -> if(ancestors.size < 200 && ancestors.add(id)) points[id]?.let(::parents) } }
        (linked+linkedMethods).forEach(::parents)
        val knowledge = normalize((item.knowledge + linked.flatMap { it.aliases + it.name } + linkedMethods.flatMap { it.aliases+it.name+it.id } + ancestors.flatMap { id -> points[id]?.let { it.aliases+it.name+it.id }.orEmpty() }).joinToString("\n"))
        val methods = normalize((item.methods + linkedMethods.flatMap { it.aliases+it.name+it.id }).joinToString("\n"))
        item.id to ItemRow(item, links[item.id]?.firstOrNull()?.let { media[it.effectiveMediaId ?: it.mediaId] }, (linked + linkedMethods).distinctBy { it.id },
            learningState(eventsByItem[item.id].orEmpty()), currentAnalyses[item.id],
            normalize(listOf(inputs.numbers[item.id].orEmpty(), item.title, item.text, item.work, item.annotation, item.collection.label, item.source, item.reason, knowledge, methods).joinToString("\n")), knowledge, methods)
    }
    val sortedRows = rows.values.filter { !it.item.archived }.sortedByDescending { it.item.updatedAt }
    val related = sortedRows.flatMap { row -> row.points.map { it.id to row } }.groupBy({ it.first }, { it.second })
    fun search(f: SearchFilter = SearchFilter()): List<ItemRow> {
        val words = normalize(f.query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val topic = normalize(f.knowledge); val method = normalize(f.method)
        return sortedRows.filter { row -> val i = row.item
            words.all { it in row.searchText } && (topic.isBlank() || topic in row.knowledgeText || row.points.any { it.id == f.knowledge }) &&
                (method.isBlank() || method in row.methods) && (f.source.isBlank() || i.source == f.source) &&
                (f.reason.isBlank() || i.reason == f.reason) && (f.kind == null || i.kind == f.kind) &&
                (f.collection == null || i.collection == f.collection) && (f.state == null || row.state == f.state) && i.createdAt in f.since..f.until
        }
    }
    fun knowledge(query: String): Map<String, List<KnowledgePoint>> {
        val q = normalize(query)
        return inputs.points.filter { it.active && (q.isBlank() || q in normalize(it.name + it.aliases.joinToString() + it.chapter)) }
            .groupBy { it.chapter }.toSortedMap()
    }
    companion object {
        fun learningState(events: List<LearningEvent>) = when (events.filter { it.kind in setOf(EvidenceKind.STUCK, EvidenceKind.SELF_UNDERSTOOD, EvidenceKind.INDEPENDENT_CORRECT) }.maxByOrNull { it.time }?.kind) {
            EvidenceKind.STUCK -> LearningState.STUCK
            EvidenceKind.SELF_UNDERSTOOD -> LearningState.UNDERSTOOD
            EvidenceKind.INDEPENDENT_CORRECT -> LearningState.VERIFIED
            else -> LearningState.UNASSESSED
        }
    }
}
