package cn.shishu.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable enum class CaptureState { OPEN, FINISHING, CLOSED }
@Serializable enum class PendingImageState { COPYING, CROP, FAILED }
@Serializable enum class ImageChoice { UNCONFIRMED, CROPPED, WHOLE }
@Serializable enum class ImageAuthor { UNKNOWN, STUDENT, TEACHER }
@Serializable data class CropRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f)
@Serializable data class CropSpec(val rect: CropRect = CropRect(), val quarterTurns: Int = 0)
@Serializable data class ImageSegment(
    val id: String = newId(), val mediaId: String, val role: MediaRole = MediaRole.UNKNOWN,
    val author: ImageAuthor = ImageAuthor.UNKNOWN, val text: String = "", val problemIndex: Int? = null,
    val attribution: String = "", val confidence: Confidence = Confidence.PENDING,
    val userEdited: Boolean = false, val cropVersion: Long = 0, val legible: Boolean = false,
) {
    override fun toString(): String = "ImageSegment(id=$id, mediaId=$mediaId, role=$role, author=$author, text=$text, problemIndex=$problemIndex, attribution=$attribution, confidence=$confidence, userEdited=$userEdited, cropVersion=$cropVersion" + if (legible) ", legible=true)" else ")"
}
@Serializable data class ImageSource(val mediaId: String, val effectiveMediaId: String, val cropVersion: Long)
@Serializable data class CaptureSession(
    val id: String = newId(), val itemId: String, val state: CaptureState = CaptureState.OPEN,
    val baseVersion: Long = 0, val importTokens: List<String> = emptyList(), val createdAt: Long = now(), val finishedAt: Long = 0,
)
@Serializable data class PendingImage(
    val id: String = newId(), val itemId: String, val originalMediaId: String? = null,
    val state: PendingImageState = PendingImageState.COPYING, val sourceUri: String = "",
    val crop: CropSpec = CropSpec(), val replacing: Boolean = false, val error: String = "", val order: Int = 0,
)

/** Business transitions only. Activity pause/disposal/recreation must never call finish. */
object Captures {
    val sources = listOf("课堂", "作业", "考试", "补充")
    val reasons = listOf("不会", "典型", "笔记", "课堂重点", "收藏")
    fun newItem(preferences: Preferences, id: String = newId()) = classify(Item(id = id, needsCheck = true), preferences.importCollection)
    fun classify(item: Item, collection: ItemCollection) = if (item.collection == collection) item else item.copy(
        collection = collection, kind = if (collection == ItemCollection.NOTE) ItemKind.NOTE else ItemKind.QUESTION,
        reason = collection.defaultReason)

    fun active(s: Snapshot, itemId: String) = s.captures.lastOrNull { it.itemId == itemId && it.state != CaptureState.CLOSED }
    fun blocked(s: Snapshot, itemId: String?) = itemId != null && (active(s, itemId) != null || s.pendingImages.any { it.itemId == itemId })
    fun begin(s: Snapshot, item: Item): Snapshot {
        active(s, item.id)?.let { active -> return s.copy(captures = s.captures.map { if (it.id == active.id) it.copy(state = CaptureState.OPEN) else it }) }
        require(!item.archived) { "归档来源不能直接编辑" }
        val existing = s.items.find { it.id == item.id }
        return s.copy(items = if (existing == null) s.items + item else s.items,
            captures = s.captures.filterNot { it.itemId == item.id } + CaptureSession(itemId = item.id, baseVersion = existing?.inputVersion ?: 0))
    }
    fun leave(s: Snapshot, itemId: String): Snapshot {
        val session = active(s,itemId) ?: return s
        val item = s.item(itemId)
        if (s.pendingImages.any { it.itemId == itemId }) return s
        if (session.baseVersion == 0L && listOf(item.title,item.text,item.work,item.annotation).all { it.isBlank() } && item.knowledge.isEmpty() && item.methods.isEmpty() && s.links.none { it.itemId == itemId }) {
            return s.copy(items = s.items.filterNot { it.id == itemId }, captures = s.captures.filterNot { it.id == session.id })
        }
        return if (session.baseVersion == item.inputVersion) s.copy(captures = s.captures.filterNot { it.id == session.id }) else s
    }
    fun finish(s: Snapshot, itemId: String): Snapshot {
        val session = active(s, itemId) ?: return s
        val item = s.item(itemId)
        if (session.baseVersion == 0L && listOf(item.title, item.text, item.work, item.annotation).all { it.isBlank() } &&
            item.knowledge.isEmpty() && item.methods.isEmpty() && s.links.none { it.itemId == itemId } && s.pendingImages.none { it.itemId == itemId }) return s.deleteItem(itemId)
        return settle(s.copy(captures = s.captures.map { if (it.id == session.id) it.copy(state = CaptureState.FINISHING) else it }))
    }
    fun settle(s: Snapshot): Snapshot = s.copy(captures = s.captures.map { session ->
        if (session.state == CaptureState.FINISHING && s.pendingImages.none { it.itemId == session.itemId } &&
            s.links.none { it.itemId == session.itemId && it.choice == ImageChoice.UNCONFIRMED })
            session.copy(state = CaptureState.CLOSED, finishedAt = now()) else session
    })
    fun recover(s: Snapshot): Snapshot = s.copy(pendingImages = s.pendingImages.map {
        if (it.state == PendingImageState.COPYING) it.copy(state = PendingImageState.FAILED, error = "图片保存被中断；请重试读取或重新选择。草稿未提交。") else it
    })
    /** A backup can carry local media, never authority to reopen an external content/file URI. */
    fun fromBackup(s: Snapshot): Snapshot = s.copy(pendingImages = s.pendingImages.map { p ->
        if (p.originalMediaId == null) p.copy(state = PendingImageState.FAILED, sourceUri = "", error = "备份未包含尚未保存的外部图片，请重新选择")
        else p.copy(state = PendingImageState.CROP, sourceUri = "", error = "")
    })
    fun reserve(s: Snapshot, itemId: String, uris: List<String>): Snapshot {
        require(active(s, itemId) != null) { "请先进入收录会话" }
        require(uris.size in 1..12) { "每次选择1–12张图片" }
        val nextOrder = ((s.links.filter { it.itemId == itemId }.map { it.order } + s.pendingImages.filter { it.itemId == itemId }.map { it.order }).maxOrNull() ?: -1) + 1
        return s.copy(pendingImages = s.pendingImages + uris.mapIndexed { n, uri -> PendingImage(itemId = itemId, sourceUri = uri, order = nextOrder + n) })
    }
    fun reserveImport(s: Snapshot, ticket: ImportTicket, uris: List<String>): Snapshot {
        val session = active(s,ticket.itemId)
        require(session != null && session.id == ticket.session && session.state == CaptureState.OPEN) { "原收录会话已结束，没有写入其他资料" }
        if (ticket.token in session.importTokens) return s
        require(session.importTokens.size < 100 && ticket.token.matches(Regex("[a-f0-9-]{36}"))) { "本次草稿导入次数已达上限" }
        return reserve(s,ticket.itemId,uris).copy(captures = s.captures.map { if (it == session) it.copy(importTokens = it.importTokens + ticket.token) else it })
    }
    fun copied(s: Snapshot, pendingId: String, media: Media): Snapshot {
        require(s.pendingImages.any { it.id == pendingId })
        return s.copy(media = s.media + media, pendingImages = s.pendingImages.map {
            if (it.id == pendingId) it.copy(originalMediaId = media.id, sourceUri = "", state = PendingImageState.CROP, error = "") else it })
    }
    fun recrop(s: Snapshot, itemId: String, mediaId: String): Snapshot {
        require(active(s, itemId) != null)
        if (s.pendingImages.any { it.itemId == itemId && it.originalMediaId == mediaId }) return s
        val link = s.links.first { it.itemId == itemId && it.mediaId == mediaId }
        return s.copy(pendingImages = s.pendingImages + PendingImage(itemId = itemId, originalMediaId = mediaId,
            state = PendingImageState.CROP, crop = link.crop ?: CropSpec(), replacing = true, order = link.order))
    }
    fun confirmImage(s: Snapshot, pendingId: String, derived: Media, crop: CropSpec, whole: Boolean): Snapshot {
        val p = s.pendingImages.first { it.id == pendingId }; val source = requireNotNull(p.originalMediaId)
        require(active(s, p.itemId) != null && derived.sourceId == source && derived.id != source && derived.crop == crop)
        val old = s.links.firstOrNull { it.itemId == p.itemId && it.mediaId == source }
        val choice = if (whole) ImageChoice.WHOLE else ImageChoice.CROPPED
        require(!whole || crop.rect == CropRect()) { "整图选择必须包含全部范围" }
        if (old?.choice == choice && old.crop == crop && s.media.find { it.id == old.effectiveMediaId }?.sha256 == derived.sha256)
            return s.copy(pendingImages = s.pendingImages.filterNot { it.id == pendingId })
        val link = (old ?: ItemMedia(p.itemId, source, MediaRole.AUTO, order = p.order)).copy(effectiveMediaId = derived.id,
            choice = choice, crop = crop, cropVersion = (old?.cropVersion ?: 0) + 1)
        val own = (s.links.filter { it.itemId == p.itemId && it.mediaId != source } + link).sortedBy { it.order }
        return s.copy(media = s.media + derived, links = s.links.filterNot { it.itemId == p.itemId } + own,
            pendingImages = s.pendingImages.filterNot { it.id == pendingId })
    }
    fun correct(s: Snapshot, itemId: String, mediaId: String, role: MediaRole, segments: List<ImageSegment>, confirmSegments: Boolean = true): Snapshot {
        require(active(s, itemId) != null) { "请在编辑会话中校正图片" }
        val link = s.links.first { it.itemId == itemId && it.mediaId == mediaId }
        require(segments.size <= 100 && segments.all { it.mediaId == mediaId && it.text.length <= 12000 && (it.problemIndex == null || it.problemIndex in 0..11) })
        return s.copy(links = s.links.map { if (it == link) it.copy(role = role, userRole = true,
            segments = if (confirmSegments) segments.map { e -> e.copy(userEdited = true, cropVersion = link.cropVersion) } else segments) else it })
    }
    fun discardPending(s: Snapshot, id: String) = s.copy(pendingImages = s.pendingImages.filterNot { it.id == id })
}

/** All network image paths select here. Never falls back from a missing crop to its original. */
object ImageInputs {
    const val MAX_IMAGES = 8
    fun selected(s: Snapshot, itemId: String): List<Pair<ItemMedia, Media>> {
        require(!Captures.blocked(s, itemId)) { "资料已保存；请完成收录及全部图片确认后再联网" }
        val links = s.links.filter { it.itemId == itemId }
        require(links.map { it.mediaId }.distinct().size == links.size) { "同一原图有多个关联，请先核对角色与识别范围" }
        require(links.size <= MAX_IMAGES) { "当前有${links.size}张图，接口输入上限为8张；请明确拆分资料，未省略任何图片" }
        val media = s.media.associateBy { it.id }
        return links.map { link ->
            require(link.choice != ImageChoice.UNCONFIRMED) { "有图片尚未确认识别范围，请进入编辑裁剪或明确使用整图" }
            val selected = requireNotNull(link.effectiveMediaId) { "有效图片引用缺失，请重新裁剪；不会发送原图" }
            require(link.choice != ImageChoice.CROPPED || selected != link.mediaId) { "裁剪必须使用独立派生图片" }
            val target = requireNotNull(media[selected]) { "有效裁剪图片缺失，请重新裁剪；不会发送原图" }
            require(selected == link.mediaId || target.sourceId == link.mediaId && target.crop == link.crop) { "派生图来源或裁剪参数不匹配，拒绝上传" }
            link to target
        }
    }
    fun sources(s: Snapshot, itemId: String) = selected(s, itemId).map { (l, m) -> ImageSource(l.mediaId, m.id, l.cropVersion) }
    fun fullText(s: Snapshot, itemId: String): String {
        val item = s.item(itemId)
        val raw = item.copy(text = if (item.aiFilledText) "" else item.text, title = if (item.aiFilledTitle) "" else item.title,
            knowledge = item.knowledge - item.aiKnowledge.toSet(), methods = item.methods - item.aiMethods.toSet(), answer = "", checkReport = "", uncertainty = "", originalText = "", aiKnowledge = emptyList(), aiMethods = emptyList(),
            work = if (item.workSource?.origin in setOf(TranscriptOrigin.AUTOMATIC, TranscriptOrigin.REJECTED, TranscriptOrigin.UNSURE)) "" else item.work,
            annotation = if (item.annotationSource?.origin in setOf(TranscriptOrigin.AUTOMATIC, TranscriptOrigin.REJECTED, TranscriptOrigin.UNSURE)) "" else item.annotation,
            workSource = null, annotationSource = null, transcriptHolds = emptyList())
        val links = selected(s, itemId).map { (l, _) -> l.copy(segments = l.segments.filter { it.cropVersion == l.cropVersion }) }
        val text = "完整当前原始输入（旧AI结论不是原资料）：\n" + codec.encodeToString(raw) +
            "\n按以下顺序联合理解图片。mediaId为来源ID；人工指定优先；不得凭颜色推断作者：\n" + codec.encodeToString(links)
        require(text.length <= OutputPolicy.CONTEXT_CHARS) { "完整资料超过80000字符输入预算，请手动拆分；没有截断原文或省略图片" }
        return text
    }
}

fun Snapshot.referencedMedia(): Set<String> {
    val direct = receipts.flatMap { it.images.flatMap { source -> listOf(source.mediaId, source.effectiveMediaId) } } + links.flatMap { listOfNotNull(it.mediaId, it.effectiveMediaId) } + pendingImages.mapNotNull { it.originalMediaId } +
        analyses.flatMap { it.imageSources.flatMap { source -> listOf(source.mediaId, source.effectiveMediaId) } } +
        dialogues.flatMap { it.images.flatMap { source -> listOf(source.mediaId, source.effectiveMediaId) } + it.fields.mapNotNull { f -> f.value.segment?.mediaId } }
    val used = direct.toMutableSet(); val byId = media.associateBy { it.id }
    fun parent(id: String) { byId[id]?.sourceId?.let { if (used.add(it)) parent(it) } }
    direct.forEach(::parent)
    return used
}
