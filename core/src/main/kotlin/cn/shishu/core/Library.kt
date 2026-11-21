package cn.shishu.core

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable data class SearchFilter(
    val query: String = "", val knowledge: String = "", val method: String = "", val source: String = "",
    val reason: String = "", val state: LearningState? = null, val since: Long = 0, val until: Long = Long.MAX_VALUE,
    val kind: ItemKind? = null, val collection: ItemCollection? = null,
)
fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim()
fun Snapshot.matchesKnowledge(item: Item, query: String): Boolean {
    if (query.isBlank()) return true
    val methodIds = methodLinks.filter { it.itemId == item.id && it.active }.map { it.methodId }.toSet()
    val linked = Knowledge.forItem(this, item.id) + knowledgePoints.filter { it.id in methodIds }
    return linked.any { it.id == query } || (item.knowledge + linked.flatMap { it.aliases + it.name }).any { normalize(query) in normalize(it) }
}
fun Snapshot.search(filter: SearchFilter = SearchFilter()): List<Item> = items.asSequence().filter { !it.archived }.filter { item ->
    val methodPoints = methodLinks.filter { it.itemId == item.id && it.active }.mapNotNull { l -> knowledgePoints.find { it.id == l.methodId } }
    val hay = normalize(listOf(item.title, item.text, item.work, item.annotation, item.collection.label, item.source, item.reason,
        (item.knowledge + Knowledge.forItem(this, item.id).flatMap { it.aliases + it.name } + methodPoints.flatMap { it.aliases + it.name }).joinToString(" "), item.methods.joinToString(" ")).joinToString("\n"))
    normalize(filter.query).split(Regex("\\s+")).filter { it.isNotEmpty() }.all { it in hay } &&
        matchesKnowledge(item, filter.knowledge) &&
        (filter.method.isBlank() || (item.methods + methodLinks.filter { it.itemId == item.id && it.active }.flatMap { link -> knowledgePoints.find { it.id == link.methodId }?.let { it.aliases + it.name + it.id }.orEmpty() }).any { normalize(filter.method) in normalize(it) }) &&
        (filter.source.isBlank() || item.source == filter.source) &&
        (filter.reason.isBlank() || item.reason == filter.reason) &&
        (filter.kind == null || item.kind == filter.kind) &&
        (filter.collection == null || item.collection == filter.collection) &&
        (filter.state == null || learningState(item.id) == filter.state) &&
        item.createdAt in filter.since..filter.until
}.sortedByDescending { it.updatedAt }.toList()

fun Snapshot.saveItem(item: Item): Snapshot {
    require(item.title.isNotBlank() || item.text.isNotBlank() || links.any { it.itemId == item.id } || Captures.active(this, item.id) != null) { "请输入题目、笔记或添加图片" }
    require(item.title.length <= 300 && item.text.length <= 60_000 && item.work.length <= 60_000 && item.annotation.length <= 30_000) { "文字超过单条资料限制" }
    val old = items.find { it.id == item.id }
    val changed = old != null && listOf(old.title, old.text, old.work, old.annotation, old.collection, old.knowledge, old.methods, old.kind, old.source, old.reason) !=
        listOf(item.title, item.text, item.work, item.annotation, item.collection, item.knowledge, item.methods, item.kind, item.source, item.reason)
    if (old == item) return this
    var edited = item.copy(transcriptHolds = old?.transcriptHolds.orEmpty())
    val bindings = mutableMapOf<ReviewKind, IntakeReceipt>()
    for (kind in transcriptKinds) {
        val source = if (item.transcript(kind) != old?.transcript(kind).orEmpty()) {
            val receipt = old?.let { TranscriptFeedback.bindingForEdit(this, it, kind) }
            if (receipt != null) bindings[kind] = receipt
            TranscriptSource(TranscriptOrigin.MANUAL, receipt?.id)
        } else old?.sourceOf(kind)
        edited = edited.withTranscript(kind, item.transcript(kind), source)
    }
    val saved = Knowledge.sync(copy(items = items.filterNot { it.id == item.id } + edited.copy(updatedAt = now(),
        aiFilledText = item.aiFilledText && old?.text == item.text, aiFilledTitle = item.aiFilledTitle && old?.title == item.title,
        aiKnowledge = if (old?.knowledge == item.knowledge) item.aiKnowledge else emptyList(),
        aiMethods = if (old?.methods == item.methods) item.aiMethods else emptyList(),
        inputVersion = if (changed) old!!.inputVersion + 1 else old?.inputVersion ?: 1,
        originalText = item.originalText.ifEmpty { old?.let { prior -> prior.originalText.ifEmpty { prior.text } } ?: item.text })), item.id, EvidenceOrigin.USER_CORRECTION)
    return bindings.entries.fold(saved) { next, (kind, receipt) -> TranscriptFeedback.holdLane(next, receipt, kind) }
}

/** Archive originals so split/merge provenance always remains inspectable. */
fun Snapshot.split(id: String, parts: List<Pair<String, String>>): Snapshot {
    require(parts.size in 2..12 && parts.all { it.first.isNotBlank() || it.second.isNotBlank() }) { "拆分需要 2–12 条有效题目" }
    val original = item(id)
    val children = parts.map { (title, text) -> original.copy(id = newId(), title = title, text = text,
        sourceIds = listOf(id), relatedIds = emptyList(), answer = "", generated = false, verification = "未核验",
        createdAt = now(), updatedAt = now(), archived = false, currentIntakeId = null, workSource = null, annotationSource = null,
        work = if (original.autoOwns(ReviewKind.WORK)) "" else original.work, annotation = if (original.autoOwns(ReviewKind.ANNOTATION)) "" else original.annotation) }
    return copy(items = items.map { if (it.id == id) it.copy(archived = true) else it } + children,
        links = links + children.flatMap { child -> links.filter { it.itemId == id }.map { it.copy(itemId = child.id) } })
}

/** Same original with conflicting crops cannot be merged by silently choosing one. */
fun combineImageLinks(links: List<ItemMedia>, target: String? = null): List<ItemMedia> =
    links.groupBy { (target ?: it.itemId) to it.mediaId }.values.map { group ->
        require(group.map { Triple(it.effectiveMediaId, it.choice, it.crop) }.distinct().size == 1) { "同一原图存在不同选区，请先明确统一识别范围；没有省略或合并图片" }
        val first = group.first(); val roles = group.flatMap { it.legacyRoles + it.role }.distinct()
        val segments = group.flatMap { it.segments }.distinct()
        require(segments.map { it.id }.distinct().size == segments.size) { "同一片段存在不同人工修订，请先核对后再合并" }
        first.copy(itemId = target ?: first.itemId, role = if (roles.size == 1) roles.single() else MediaRole.MIXED,
            legacyRoles = if (group.size > 1) roles else first.legacyRoles, userRole = group.any { it.userRole }, segments = segments)
    }

fun Snapshot.merge(ids: List<String>, title: String): Snapshot {
    require(ids.distinct().size in 2..12) { "请选择 2–12 条资料合并" }
    val originals = ids.distinct().map { item(it) }
    require(originals.none { it.archived }) { "不能合并已归档的来源" }
    val combined = Item(title = title.ifBlank { originals.first().title }, kind = originals.first().kind,
        text = originals.joinToString("\n\n") { it.text }, work = originals.map { it.work }.filter { it.isNotBlank() }.joinToString("\n\n"),
        annotation = originals.map { it.annotation }.filter { it.isNotBlank() }.joinToString("\n\n"),
        source = originals.first().source, reason = originals.first().reason, collection = originals.first().collection,
        knowledge = originals.flatMap { it.knowledge }.distinct(), methods = originals.flatMap { it.methods }.distinct(),
        sourceIds = ids.distinct(), needsCheck = originals.any { it.needsCheck })
    return copy(items = items.map { if (it.id in ids) it.copy(archived = true) else it } + combined,
        links = links + combineImageLinks(links.filter { it.itemId in ids }, combined.id).mapIndexed { index, link -> link.copy(order = index) })
}

fun Snapshot.deleteItem(id: String): Snapshot {
    require(items.none { id in it.sourceIds }) { "这条资料是拆分/合并的来源，请先删除引用它的条目" }
    val eventIds = events.filter { it.itemId == id }.map { it.id }.toSet()
    val attemptIds = methodAttempts.filter { it.itemId == id }.map { it.id }.toSet()
    return copy(receipts = receipts.filterNot { it.sourceId == id }, items = items.filterNot { it.id == id }.map { it.copy(relatedIds = it.relatedIds - id) },
        methodAttempts = methodAttempts.filterNot { it.itemId == id }, methodLinks = methodLinks.filterNot { it.itemId == id },
        links = links.filterNot { it.itemId == id }, events = events.filterNot { it.itemId == id },
        memories = memories.filterNot { it.itemId == id || it.eventIds.any(eventIds::contains) },
        messages = messages.filterNot { it.itemId == id }.map { it.copy(citations = it.citations - id, status = if (id in it.citations) "来源已删除，历史内容已失效" else it.status) },
        jobs = jobs.filterNot { it.itemId == id }, reviews = reviews.map { it.copy(itemIds = it.itemIds - id,
            completedIds = it.completedIds - id, skippedIds = it.skippedIds - id) },
        knowledgeLinks = knowledgeLinks.filterNot { it.itemId == id }, analyses = analyses.filterNot { it.itemId == id },
        tasks = tasks.filterNot { it.itemId == id },
        dialogues = dialogues.filterNot { it.itemId == id }.map { d -> if (d.targets.any { it.itemId == id }) d.copy(invalidReason = "核对子题已删除，旧会话仅供查看", revision = d.revision + 1) else d },
        reviewTurns = reviewTurns.filterNot { turn -> dialogues.any { d -> d.id == turn.dialogueId && d.itemId == id } },
        captures = captures.filterNot { it.itemId == id }, pendingImages = pendingImages.filterNot { it.itemId == id },
        preferences = preferences.copy(suppressedEventIds = preferences.suppressedEventIds - eventIds + attemptIds, contextEpoch = maxOf(now(), preferences.contextEpoch + 1)))
}
