package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import coil.compose.AsyncImage
import java.io.File

fun MediaRole.label(): String = when(this) {
    MediaRole.AUTO -> "自动识别"; MediaRole.QUESTION -> "题干 / 附图"; MediaRole.WORK -> "学生作答"
    MediaRole.ANNOTATION -> "批注 / 订正"; MediaRole.NOTE -> "笔记"; MediaRole.MIXED -> "混合内容"; MediaRole.UNKNOWN -> "归属未知"
}
fun ImageAuthor.label() = when(this) { ImageAuthor.UNKNOWN -> "作者未知"; ImageAuthor.STUDENT -> "学生"; ImageAuthor.TEACHER -> "教师" }

@Composable fun CaptureScreen(vm: StudyViewModel, s: Snapshot, itemId: String, pick: () -> Unit, camera: () -> Unit,
    finish: () -> Unit, crop: (String) -> Unit) {
    val editing by vm.draft.collectAsStateWithLifecycle()
    val item = editing?.takeIf { it.id == itemId } ?: s.items.find { it.id == itemId } ?: return
    val session = Captures.active(s, itemId)?.id ?: return
    val page = LocalEditorPage.current
    fun edit(update: (Item) -> Item) = vm.editDraft(itemId, session, update = update)
    fun bind(id: String, label: String, limit: Int, read: (Item) -> String, set: (Item, String) -> Item) =
        page.group.bind("$session:$id", label, read(item), limit) { change ->
            vm.editDraft(itemId, session, { saved ->
                if (saved) change.owner.acknowledge(change) else change.owner.failed(change, vm.state.value.items.find { it.id == itemId }?.let(read).orEmpty())
            }, { change.owner.pending(change) && change.owner.conflict == null }, { read(it) == change.before }) { set(it, change.text) }
        }
    val body = bind("body", "题干 / 笔记正文", 60000, Item::text) { latest, text -> latest.copy(text = text) }
    val work = bind("work", "我的原始作答过程", 60000, Item::work) { latest, text -> latest.copy(work = text) }
    val annotation = bind("annotation", "批注 / 教师订正（不作为学生错误）", 30000, Item::annotation) { latest, text -> latest.copy(annotation = text) }
    val fields = listOf(body, work, annotation)
    SideEffect { vm.state.value.items.find { it.id == itemId }?.let { latest ->
        body.draft.observe(latest.text); work.draft.observe(latest.work); annotation.draft.observe(latest.annotation)
    } }
    val index = LocalLibrary.current.index
    val links = s.links.filter { it.itemId == itemId }
    val pending = s.pendingImages.filter { it.itemId == itemId }
    var removing by remember { mutableStateOf<ItemMedia?>(null) }
    var dropping by remember { mutableStateOf<PendingImage?>(null) }
    LazyPage {
        block("capture-info") {
            Text("收好资料，再开始整理", style = MaterialTheme.typography.headlineSmall)
            Text("返回保留草稿；只有点下保存，才按这次的授权整理。", style = MaterialTheme.typography.bodySmall)
            if (pending.isNotEmpty()) Text("${pending.size} 张待处理图片；全部确认后才能整理", color = MaterialTheme.colorScheme.tertiary)
        }
        items(pending, key = { "pending:${it.id}" }, contentType = { "pending-image" }) { p ->
            SheetCard(if (p.replacing) "重新裁剪 · 原图保留" else "待确认的新图片") {
                p.originalMediaId?.let { id -> index.media[id]?.let { media ->
                    AsyncImage(File(vm.repo.mediaDir, media.file), "待处理原图，仅本机", Modifier.fillMaxWidth().height(180.dp))
                } }
                when(p.state) {
                    PendingImageState.COPYING -> Text("正在保存原图，稍后继续裁剪")
                    PendingImageState.CROP -> Button({ crop(p.id) }) { Text("裁剪 / 确认识别范围") }
                    PendingImageState.FAILED -> { Text(p.error); if (p.sourceUri.isNotBlank()) TextButton({ vm.captureAction { vm.repo.retryImage(p.id) } }) { Text("重试保存原图") } }
                }
                TextButton({ dropping = p }) { Text(if (p.replacing) "取消这次重裁" else "移除这张待处理图片") }
            }
        }
        items(links, key = { "image:${it.mediaId}" }, contentType = { "capture-image" }) { link ->
            SheetCard("图片 ${links.indexOf(link) + 1} · ${link.role.label()}") {
                val displayed = link.effectiveMediaId ?: link.mediaId
                index.media[displayed]?.let { media -> AsyncImage(File(vm.repo.mediaDir, media.file), "当前识别范围", Modifier.fillMaxWidth().height(210.dp)) }
                Text(when(link.choice) { ImageChoice.UNCONFIRMED -> "尚未确认范围，不会联网。旧版图片也请先确认。"; ImageChoice.CROPPED -> "只发送已确认的裁剪范围"; ImageChoice.WHOLE -> "你已明确选择整张图片" }, style = MaterialTheme.typography.bodySmall)
                Choices(MediaRole.entries.map { it.label() }, link.role.label()) { label -> vm.captureAction {
                    vm.repo.change { Captures.correct(it, itemId, link.mediaId, MediaRole.entries.first { role -> role.label() == label }, link.segments, confirmSegments = false) }
                } }
                Row {
                    TextButton({ vm.captureAction { vm.repo.change { Captures.recrop(it, itemId, link.mediaId) }; crop(vm.state.value.pendingImages.first { it.itemId == itemId && it.originalMediaId == link.mediaId }.id) } }) { Text("从原图重新裁剪") }
                    TextButton({
                        val inferred = s.analyses.lastOrNull { it.itemId == itemId && it.inputVersion == s.item(itemId).inputVersion }?.segments.orEmpty()
                        page.form = SegmentForm(link, link.segments.ifEmpty { inferred.filter { it.mediaId == link.mediaId } })
                    }) { Text("分段 / 作者 / 归属") }
                }
                Row {
                    TextButton({ vm.captureAction { vm.repo.change { current ->
                        val own = current.links.filter { it.itemId == itemId }.toMutableList(); val at = own.indexOfFirst { it.mediaId == link.mediaId }
                        if (at > 0) java.util.Collections.swap(own, at, at-1)
                        current.copy(links = current.links.filterNot { it.itemId == itemId } + own.mapIndexed { index, link -> link.copy(order = index) })
                    } } }, enabled = links.firstOrNull() != link) { Text("上移") }
                    TextButton({ vm.captureAction { vm.repo.change { current ->
                        val own = current.links.filter { it.itemId == itemId }.toMutableList(); val at = own.indexOfFirst { it.mediaId == link.mediaId }
                        if (at in 0 until own.lastIndex) java.util.Collections.swap(own, at, at+1)
                        current.copy(links = current.links.filterNot { it.itemId == itemId } + own.mapIndexed { index, link -> link.copy(order = index) })
                    } } }, enabled = links.lastOrNull() != link) { Text("下移") }
                    TextButton({ removing = link }) { Text("移除图片") }
                }
            }
        }
        block("text") {
            Choices(ItemCollection.entries, item.collection, ItemCollection::label) { collection ->
                edit { Captures.classify(it, collection) }
            }

            CompactEditor(body, 4)
        }
        block("student-work") { CompactEditor(work, 3) }
        block("annotation") { CompactEditor(annotation, 2) }
        block("capture-details") {
            ExpandSection("标题与更多信息", "知识 / 方法 / 来源 / 人工核验") {
                Field(item.title,"标题（选填）",{ title -> edit { it.copy(title = title) } })
                var knowledge by remember(item.id) { mutableStateOf(item.knowledge.joinToString("，")) }
                var method by remember(item.id) { mutableStateOf(item.methods.joinToString("，")) }
                Field(knowledge, "知识点，逗号分隔", { text -> knowledge = text; edit { it.copy(knowledge = tags(text)) } })
                Field(method, "方法，逗号分隔", { text -> method = text; edit { it.copy(methods = tags(text)) } })
                Text("资料来源")
                Choices(Captures.sources, item.source) { source -> edit { it.copy(source = source) } }
                Text("收录原因")
                Choices(Captures.reasons, item.reason) { reason -> edit { it.copy(reason = reason) } }
                Text("关联题目 / 笔记")
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(index.sortedRows.filter { it.item.id != itemId }, key = { it.item.id }, contentType = { "related" }) { row ->
                        Row { Checkbox(row.item.id in item.relatedIds, { checked -> edit { it.copy(relatedIds = if (checked) (it.relatedIds + row.item.id).distinct().take(200) else it.relatedIds - row.item.id) } }); Text(row.item.title, Modifier.padding(top = 12.dp)) }
                    }
                }
                Row { Checkbox(!item.needsCheck, { checked -> edit { it.copy(needsCheck = !checked) } }); Text("已对照原图核验题干", Modifier.padding(top = 12.dp)) }
            }
        }
        block("append") { OutlinedButton(pick,Modifier.fillMaxWidth()){Text("从相册追加图片")}; TextButton(camera){Text("再拍一张")} }
        block("completion") { Surface(tonalElevation=3.dp) { Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp)) {
            if (links.size > ImageInputs.MAX_IMAGES) Text("已保存${links.size}张；单次联网上限8张。请明确拆分，应用不会偷偷省略图片。", color = MaterialTheme.colorScheme.error)
            Text(if(s.preferences.autoAnalysis && s.preferences.autoConsent) "完成后按已有授权整理有效输入" else "本次只存本机，不联网")
            val next=pending.firstOrNull { it.state==PendingImageState.CROP }
            val old=links.firstOrNull { it.choice==ImageChoice.UNCONFIRMED && pending.none { p->p.originalMediaId==it.mediaId } }
            if(next!=null) Button({crop(next.id)},Modifier.fillMaxWidth()){Text("确认剩余 ${pending.size} 张的范围")}
            else if(old!=null) Button({vm.captureAction { vm.repo.change { Captures.recrop(it,itemId,old.mediaId) };crop(vm.state.value.pendingImages.first { it.itemId==itemId && it.originalMediaId==old.mediaId }.id) }},Modifier.fillMaxWidth()){Text("确认旧图的识别范围")}
            else Button(finish, Modifier.fillMaxWidth(),enabled=pending.isEmpty() && fields.all { it.draft.saved }) { Text(if(item.kind==ItemKind.NOTE) "保存笔记" else "完成收录") }
        } } }
    }
    EditorOverlay(page.group, fields)
    removing?.let { link -> Confirm("移除这张图片？", "从本题输入移除，旧分析失效；原图及历史证据仍保留，清理未引用附件另需确认。", { removing = null }) {
        vm.captureAction { vm.repo.change { it.copy(links = it.links.filterNot { l -> l.itemId == itemId && l.mediaId == link.mediaId },
            pendingImages = it.pendingImages.filterNot { p -> p.itemId == itemId && p.originalMediaId == link.mediaId }) }; removing = null }
    } }
    dropping?.let { p -> Confirm("${if (p.replacing) "取消本次重裁" else "移除待处理图片"}？", "已保存的原图不会立即删除。重新裁剪时先前确认的图片仍保留。", { dropping = null }) {
        vm.captureAction { vm.repo.change { Captures.discardPending(it, p.id) }; dropping = null }
    } }
    (page.form as? SegmentForm)?.let { form -> SegmentEditor(form, { page.form = null }) { role, segments ->
        if (!form.saving && page.form === form) { form.saving = true; vm.captureAction { try {
            vm.repo.change { current ->
                require(Captures.active(current, itemId)?.id == session && current.links.find { it.itemId == itemId && it.mediaId == form.link.mediaId } == form.link) { "图片范围或片段已变化，请取消并重新对照" }
                Captures.correct(current, itemId, form.link.mediaId, role, segments)
            }; if (page.form === form) page.form = null
        } finally { form.saving = false } } }
    } }
}

private class SegmentForm(val link: ItemMedia, initial: List<ImageSegment>) : EditorForm() {
    var segments by mutableStateOf(initial)
    var role by mutableStateOf(link.role)
}

@Composable private fun SegmentEditor(form: SegmentForm, close: () -> Unit, save: (MediaRole, List<ImageSegment>) -> Unit) {
    val link = form.link; val segments = form.segments
    fun edit(id: String, update: (ImageSegment) -> ImageSegment) { form.segments = form.segments.map { if (it.id == id) update(it) else it } }
    val fields = buildMap {
        segments.forEach { segment ->
            fun bind(name: String, label: String, initial: String, limit: Int, update: (ImageSegment, String) -> ImageSegment) {
                val key = "${segment.id}:$name"
                put(key, form.group.bind(key, label, initial, limit) { change -> edit(segment.id) { update(it, change.text) }; change.owner.acknowledge(change) })
            }
            bind("text", "此片段原文", segment.text, 12000) { old, text -> old.copy(text = text) }
            bind("attribution", "作者与题目归属依据", segment.attribution, 2000) { old, text -> old.copy(attribution = text) }
        }
    }
    EditorFormDialog(form, fields.values.toList(), "校正图片内容来源", close, {
        TextButton({ save(form.role, form.segments.map { it.copy(confidence = Confidence.CONFIRMED) }) }, enabled = form.group.ready && !form.saving) { Text("确认人工修订") }
    }) {
        LazyPage {
            block("heading") {
                Text("可把同一图分成题干、作答、批注等多个片段。颜色和手写本身不能证明作者；不清楚就保持未知。保存后人工指定优先。", style = MaterialTheme.typography.bodySmall)
                if (segments.any { it.cropVersion != link.cropVersion }) Text("包含旧裁剪范围的标注；请逐条核对，保存表示确认用于当前范围。", color = MaterialTheme.colorScheme.error)
                Choices(MediaRole.entries.map { it.label() }, form.role.label()) { form.role = MediaRole.entries.first { r -> r.label() == it } }
            }
            items(segments, key = { it.id }, contentType = { "segment" }) { segment ->
                SheetCard("片段 ${segments.indexOf(segment) + 1}") {
                    CompactEditor(fields.getValue("${segment.id}:text"), 3)
                    Choices(listOf(MediaRole.QUESTION, MediaRole.WORK, MediaRole.ANNOTATION, MediaRole.NOTE, MediaRole.UNKNOWN).map { it.label() }, segment.role.label()) { value -> edit(segment.id) { it.copy(role = MediaRole.entries.first { role -> role.label() == value }) } }
                    Choices(ImageAuthor.entries.map { it.label() }, segment.author.label()) { value -> edit(segment.id) { it.copy(author = ImageAuthor.entries.first { author -> author.label() == value }) } }
                    var index by remember(segment.id) { mutableStateOf(segment.problemIndex?.plus(1)?.toString().orEmpty()) }
                    Field(index, "对应题号1–12（留空=未知）", { text -> index = text; edit(segment.id) { it.copy(problemIndex = text.toIntOrNull()?.takeIf { n -> n in 1..12 }?.minus(1)) } })
                    CompactEditor(fields.getValue("${segment.id}:attribution"), 2)
                    TextButton({ form.segments = form.segments.filterNot { it.id == segment.id }; form.group.forget("${segment.id}:text"); form.group.forget("${segment.id}:attribution") }) { Text("从本次校正中移除此片段") }
                }
            }
            block("save") {
                OutlinedButton({ form.segments = form.segments + ImageSegment(mediaId = link.mediaId, problemIndex = 0, cropVersion = link.cropVersion) }, enabled = segments.size < 100) { Text("添加片段") }
            }
        }
    }
}
