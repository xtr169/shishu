package cn.shishu.study.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import coil.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun dateLabel(time: Long): String = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))
fun tags(text: String): List<String> = text.split(Regex("[,，、\\n]")).map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun LibraryScreen(s: Snapshot, open: (String) -> Unit, add: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var knowledge by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    var stateLabel by rememberSaveable { mutableStateOf("全部") }
    var days by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf(false) }
    val results = remember(s, query, knowledge, method, source, reason, stateLabel, days) {
        s.search(SearchFilter(query, knowledge, method, source, reason, LearningState.entries.find { it.label() == stateLabel },
            since = if (days == 0) 0 else now() - days * 86_400_000L))
    }
    Column(Modifier.padding(horizontal = 20.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(query, "搜索题干、笔记或中文标签", { query = it })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ filter = true }) { Text("组合筛选 · ${results.size} 条") }
            Button(add) { Text("新建资料") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (results.isEmpty()) item { EmptyState("暂无匹配资料", "试试更短的关键词，或清除筛选。中文可直接连续输入。") }
            items(results, key = { it.id }) { item -> ItemCard(item, s) { open(item.id) } }
        }
    }
    if (filter) ModalBottomSheet(onDismissRequest = { filter = false }) {
        Page {
            Text("组合筛选", style = MaterialTheme.typography.titleLarge)
            Field(knowledge, "知识点", { knowledge = it }); Field(method, "方法", { method = it })
            Choices(listOf("全部", "课堂重点", "作业", "考试", "补充"), source.ifBlank { "全部" }) { source = if (it == "全部") "" else it }
            Choices(listOf("全部", "不会", "典型", "课堂重点", "收藏"), reason.ifBlank { "全部" }) { reason = if (it == "全部") "" else it }
            Choices(listOf("全部") + LearningState.entries.map { it.label() }, stateLabel) { stateLabel = it }
            Choices(listOf("全部日期", "近 7 天", "近 30 天"), when(days) { 7 -> "近 7 天"; 30 -> "近 30 天"; else -> "全部日期" }) {
                days = when(it) { "近 7 天" -> 7; "近 30 天" -> 30; else -> 0 }
            }
            Button({ filter = false }, Modifier.fillMaxWidth()) { Text("查看结果") }
            TextButton({ query = ""; knowledge = ""; method = ""; source = ""; reason = ""; stateLabel = "全部"; days = 0 }) { Text("清除全部筛选") }
        }
    }
}

@Composable fun EditorScreen(original: Item?, s: Snapshot, save: (Item) -> Unit, dirty: (Boolean) -> Unit = {}) {
    val draftId = rememberSaveable(original?.id) { original?.id ?: newId() }
    val initial = remember(draftId) { original ?: Item(id = draftId) }
    var title by rememberSaveable(initial.id) { mutableStateOf(initial.title) }
    var text by rememberSaveable(initial.id) { mutableStateOf(initial.text) }
    var work by rememberSaveable(initial.id) { mutableStateOf(initial.work) }
    var annotation by rememberSaveable(initial.id) { mutableStateOf(initial.annotation) }
    var knowledge by rememberSaveable(initial.id) { mutableStateOf(initial.knowledge.joinToString("，")) }
    var method by rememberSaveable(initial.id) { mutableStateOf(initial.methods.joinToString("，")) }
    var kind by rememberSaveable(initial.id) { mutableStateOf(initial.kind) }
    var source by rememberSaveable(initial.id) { mutableStateOf(initial.source) }
    var reason by rememberSaveable(initial.id) { mutableStateOf(initial.reason) }
    var checked by rememberSaveable(initial.id) { mutableStateOf(!initial.needsCheck) }
    var related by rememberSaveable(initial.id) { mutableStateOf(initial.relatedIds) }
    SideEffect { dirty(title != initial.title || text != initial.text || work != initial.work || annotation != initial.annotation ||
        kind != initial.kind || source != initial.source || reason != initial.reason || knowledge != initial.knowledge.joinToString("，") || method != initial.methods.joinToString("，") || checked == initial.needsCheck || related != initial.relatedIds) }
    Page {
        Choices(ItemKind.entries.map { it.label() }, kind.label()) { value -> kind = ItemKind.entries.first { it.label() == value } }
        Field(title, "标题", { title = it }); Field(text, "题干 / 笔记正文（支持 LaTeX）", { text = it }, 5)
        Field(work, "我的作答过程", { work = it }, 3); Field(annotation, "老师批注 / 自己的备注", { annotation = it }, 2)
        Field(knowledge, "知识点（逗号分隔）", { knowledge = it }); Field(method, "方法（逗号分隔）", { method = it })
        Text("来源"); Choices(listOf("课堂重点", "作业", "考试", "补充"), source) { source = it }
        Text("收录原因（与学习表现分开记录）"); Choices(listOf("不会", "典型", "课堂重点", "收藏"), reason) { reason = it }
        Row { Checkbox(checked, { checked = it }); Text("我已对照原图核对题干", Modifier.padding(top = 12.dp)) }
        if (s.items.any { it.id != initial.id && !it.archived }) {
            Text("关联题目 / 笔记", style = MaterialTheme.typography.titleMedium)
            s.items.filter { it.id != initial.id && !it.archived }.take(60).forEach { item ->
                Row { Checkbox(item.id in related, { related = if (it) related + item.id else related - item.id }); Text(item.title, Modifier.padding(top = 12.dp)) }
            }
        }
        Button({ save(initial.copy(title = title.trim(), text = text, work = work, annotation = annotation, knowledge = tags(knowledge),
            methods = tags(method), kind = kind, source = source, reason = reason, needsCheck = !checked, relatedIds = related)) }, Modifier.fillMaxWidth()) { Text("保存到本机") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun DetailScreen(vm: StudyViewModel, s: Snapshot, item: Item, open: (String) -> Unit,
    edit: () -> Unit, pick: () -> Unit, camera: () -> Unit, deleted: () -> Unit,
    extras: @Composable ColumnScope.() -> Unit = {}) {
    var deleting by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf("") }
    var splitText by remember { mutableStateOf("") }
    var mergeIds by remember { mutableStateOf(listOf(item.id)) }
    var preview by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf<String?>(null) }
    var answer by rememberSaveable(item.id) { mutableStateOf(false) }
    Page {
        Text(item.title.ifBlank { "学习资料" }, style = MaterialTheme.typography.headlineSmall)
        Text("${item.kind.label()} · ${item.source} · ${dateLabel(item.createdAt)}", color = MaterialTheme.colorScheme.secondary)
        Text("学习情况：${s.learningState(item.id).label()}；收录原因：${item.reason}", style = MaterialTheme.typography.bodySmall)
        if (item.archived) Text("原始来源已归档，保留内容供核对。")
        if (item.needsCheck) SheetCard("待核验") { Text(item.uncertainty.ifBlank { "请对照原图检查题干与条件，再编辑校正。" }) }
        SheetCard("${item.kind.label()}正文") { MathText(item.text.ifBlank { "原图已保存，尚未填写或识别正文。" }) }
        s.links.filter { it.itemId == item.id }.forEach { link ->
            Card(onClick = { zoom = link.mediaId }) {
                AsyncImage(vm.repo.mediaFile(link.mediaId), "原始图片，点击放大", Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 340.dp))
                Text("${when(link.role) { MediaRole.QUESTION -> "题干 / 附图"; MediaRole.WORK -> "我的作答"; MediaRole.ANNOTATION -> "老师批注" }} · 点击缩放", Modifier.padding(8.dp))
            }
            Choices(listOf("题干", "作答", "批注"), when(link.role) { MediaRole.QUESTION -> "题干"; MediaRole.WORK -> "作答"; MediaRole.ANNOTATION -> "批注" }) { value ->
                vm.action { vm.repo.change { current -> current.copy(links = current.links.map { if (it == link) it.copy(role = when(value) { "作答" -> MediaRole.WORK; "批注" -> MediaRole.ANNOTATION; else -> MediaRole.QUESTION }) else it }.distinct()) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { OutlinedButton(pick) { Text("追加图片") }; OutlinedButton(camera) { Text("拍照追加") }; TextButton(edit) { Text("编辑") } }
        if (item.work.isNotBlank()) SheetCard("我的作答") { MathText(item.work) }
        if (item.annotation.isNotBlank()) SheetCard("批注") { MathText(item.annotation) }
        if (item.originalText.isNotBlank() && item.originalText != item.text) SheetCard("保留的原始输入") { MathText(item.originalText) }
        if (item.generated) SheetCard("AI 生成练习 · ${item.verification}") {
            Text("训练目标：${item.trainingGoal}")
            TextButton({ answer = !answer }) { Text(if (answer) "收起参考答案" else "展开参考答案") }
            AnimatedVisibility(answer, enter = fadeIn(tween(if (LocalReduceMotion.current) 0 else 180)), exit = fadeOut(tween(if (LocalReduceMotion.current) 0 else 150))) {
                Column { MathText(item.answer); if (item.checkReport.isNotBlank()) MathText("模型复核（不保证正确）：\n${item.checkReport}") }
            }
            if (item.verification != "用户已核验") TextButton({ vm.action { vm.repo.change { it.saveItem(item.copy(verification = "用户已核验")) } } }) { Text("我已对照条件和答案核验，可加入复习") }
        }
        item.sourceIds.forEach { id -> TextButton({ open(id) }) { Text("原始来源：${s.item(id).title}") } }
        (item.relatedIds + s.items.filter { item.id in it.relatedIds }.map { it.id }).distinct().forEach { id -> TextButton({ open(id) }) { Text("关联资料：${s.item(id).title}") } }
        extras()
        if (s.events.any { it.itemId == item.id }) SheetCard("学习记录") {
            s.events.filter { it.itemId == item.id }.sortedByDescending { it.time }.forEach { Text("${dateLabel(it.time)} · ${it.kind.label()}\n${it.detail}") }
        }
        if (!item.archived) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ operation = "split" }) { Text("手动拆分") }
            OutlinedButton({ operation = "merge" }) { Text("合并资料") }
        }
        TextButton({ deleting = true }) { Text("删除这条资料", color = MaterialTheme.colorScheme.error) }
    }
    if (deleting) Confirm("删除资料？", "将删除此条目和相关讨论、学习事件及记忆。拆并来源若仍被引用会受到保护。", { deleting = false }) {
        vm.action { vm.repo.change { it.deleteItem(item.id) }; deleting = false; deleted() }
    }
    if (operation.isNotEmpty()) ModalBottomSheet(onDismissRequest = { operation = ""; preview = false }) {
        Page {
            Text(if (operation == "split") "拆分资料" else "合并资料", style = MaterialTheme.typography.titleLarge)
            Text("原条目会归档，原图及文字保留。新条目不会继承学习能力判断。")
            if (operation == "split") {
                Text("每条正文之间用单独一行 --- 分隔；每条的首行作为标题。")
                Field(splitText, "第一条\n正文\n---\n第二条\n正文", { splitText = it; preview = false }, 6)
            } else s.search().filter { it.id != item.id }.forEach { other ->
                Row { Checkbox(other.id in mergeIds, { mergeIds = if (it) mergeIds + other.id else mergeIds - other.id; preview = false }); Text(other.title, Modifier.padding(top = 12.dp)) }
            }
            val parts = splitText.split(Regex("(?m)^---\\s*$")).map { it.trim() }.filter { it.isNotBlank() }
            if (preview) {
                Text(if (operation == "split") "预览：将生成 ${parts.size} 条，均关联原图" else "预览：合并 ${mergeIds.size} 条，按选择顺序保留正文和图片")
                if (operation == "split") parts.forEach { Text(it.take(180)) }
                Button({ vm.action {
                    vm.repo.change { if (operation == "split") it.split(item.id, parts.map { p -> p.lineSequence().first().take(300) to p }) else it.merge(mergeIds, item.title) }
                    operation = ""; preview = false; deleted()
                } }, Modifier.fillMaxWidth()) { Text("确认执行") }
            } else Button({ preview = true }) { Text("预览变更") }
        }
    }
    zoom?.let { mediaId -> Dialog(onDismissRequest = { zoom = null }) {
        var scale by remember { mutableFloatStateOf(1f) }; var x by remember { mutableFloatStateOf(0f) }; var y by remember { mutableFloatStateOf(0f) }
        Surface { Column {
            Text("双指缩放与平移", Modifier.padding(12.dp))
            AsyncImage(vm.repo.mediaFile(mediaId), "原始资料大图", Modifier.fillMaxWidth().height(440.dp).pointerInput(Unit) {
                detectTransformGestures { _, pan, zoomFactor, _ -> scale = (scale * zoomFactor).coerceIn(1f, 6f); x += pan.x; y += pan.y }
            }.graphicsLayer(scaleX = scale, scaleY = scale, translationX = x, translationY = y))
            TextButton({ zoom = null }) { Text("关闭") }
        } }
    } }
}
