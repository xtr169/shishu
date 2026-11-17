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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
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
    var collection by rememberSaveable { mutableStateOf<ItemCollection?>(null) }
    var filter by rememberSaveable { mutableStateOf(false) }
    val index = LocalLibrary.current.index
    val results = backgroundValue(emptyList<ItemRow>(), index, query, knowledge, method, source, reason, stateLabel, days, collection) {
        index.search(SearchFilter(query, knowledge, method, source, reason, LearningState.entries.find { it.label() == stateLabel },
            since = if (days == 0) 0 else now() - days * 86_400_000L, collection = collection))
    }
    Column(Modifier.padding(horizontal = 20.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索题干、知识或笔记") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = MaterialTheme.shapes.large, singleLine = true)
        Choices(listOf("全部") + ItemCollection.entries.map { it.label() }, collection?.label() ?: "全部") { label -> collection = ItemCollection.entries.find { it.label() == label } }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ filter = true }) { Text("组合筛选 · ${results.size} 条") }
            Button(add) { Text("新建资料") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if (results.isEmpty()) item { EmptyState("暂无匹配资料", "试试更短的关键词，或清除筛选。中文可直接连续输入。") }
            items(results, key = { it.item.id }, contentType = { "item" }) { row -> ItemCard(row.item) { open(row.item.id) } }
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
    val initial = remember(draftId) { original ?: Item(id = draftId, collection = s.preferences.importCollection, reason = when(s.preferences.importCollection) { ItemCollection.WRONG -> "不会"; ItemCollection.CLASSROOM -> "课堂重点"; ItemCollection.NOTE -> "笔记"; else -> "收藏" }, kind = if (s.preferences.importCollection == ItemCollection.NOTE) ItemKind.NOTE else ItemKind.QUESTION) }
    var title by rememberSaveable(initial.id) { mutableStateOf(initial.title) }
    var text by rememberSaveable(initial.id) { mutableStateOf(initial.text) }
    var work by rememberSaveable(initial.id) { mutableStateOf(initial.work) }
    var annotation by rememberSaveable(initial.id) { mutableStateOf(initial.annotation) }
    var knowledge by rememberSaveable(initial.id) { mutableStateOf(initial.knowledge.joinToString("，")) }
    var method by rememberSaveable(initial.id) { mutableStateOf(initial.methods.joinToString("，")) }
    var collection by rememberSaveable(initial.id) { mutableStateOf(initial.collection) }
    var kind by rememberSaveable(initial.id) { mutableStateOf(initial.kind) }
    var source by rememberSaveable(initial.id) { mutableStateOf(initial.source) }
    var reason by rememberSaveable(initial.id) { mutableStateOf(initial.reason) }
    var checked by rememberSaveable(initial.id) { mutableStateOf(!initial.needsCheck) }
    var related by rememberSaveable(initial.id) { mutableStateOf(initial.relatedIds) }
    SideEffect { dirty(title != initial.title || text != initial.text || work != initial.work || annotation != initial.annotation ||
        collection != initial.collection || kind != initial.kind || source != initial.source || reason != initial.reason || knowledge != initial.knowledge.joinToString("，") || method != initial.methods.joinToString("，") || checked == initial.needsCheck || related != initial.relatedIds) }
    Page {
        Choices(ItemCollection.entries.map { it.label() }, collection.label()) { value ->
            collection = ItemCollection.entries.first { it.label() == value }; kind = if (collection == ItemCollection.NOTE) ItemKind.NOTE else ItemKind.QUESTION
            reason = when(collection) { ItemCollection.WRONG -> "不会"; ItemCollection.CLASSROOM -> "课堂重点"; ItemCollection.NOTE -> "笔记"; else -> "收藏" }
        }
        Field(title, "标题", { title = it }); Field(text, "题干 / 笔记正文（支持 LaTeX）", { text = it }, 5)
        Field(work, "我的作答过程", { work = it }, 3); Field(annotation, "老师批注（不作为学生原始错误）", { annotation = it }, 2)
        ExpandSection("更多资料信息", "知识关联 / 来源 / 方法") {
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
        }
        Button({ save(initial.copy(title = title.trim(), text = text, work = work, annotation = annotation, knowledge = tags(knowledge),
            methods = tags(method), kind = kind, collection = collection, source = source, reason = reason, needsCheck = !checked, relatedIds = related)) }, Modifier.fillMaxWidth()) { Text("保存到本机") }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun DetailScreen(vm: StudyViewModel, s: Snapshot, item: Item, open: (String) -> Unit,
    edit: () -> Unit, pick: () -> Unit, camera: () -> Unit, deleted: () -> Unit, topic: (String) -> Unit,
    tasks: () -> Unit, chat: () -> Unit, extras: @Composable ColumnScope.() -> Unit = {}) {
    var deleting by remember { mutableStateOf(false) }; var operation by remember { mutableStateOf("") }
    var splitText by remember { mutableStateOf("") }; var mergeIds by remember { mutableStateOf(listOf(item.id)) }
    var preview by remember { mutableStateOf(false) }; var zoom by remember { mutableStateOf<String?>(null) }
    var answer by rememberSaveable(item.id) { mutableStateOf(false) }; var tab by rememberSaveable(item.id) { mutableStateOf("题目") }
    val index = LocalLibrary.current.index
    val itemLinks = index.links[item.id].orEmpty()
    val events = remember(s.events, item.id) { s.events.filter { it.itemId == item.id }.sortedByDescending { it.time } }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { LazyPage {
            block("heading") {
            Text(item.title.ifBlank { "学习资料" }, style = MaterialTheme.typography.headlineSmall)
            Text("${item.collection.label()} · ${item.source} · ${dateLabel(item.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            if (item.archived) Text("保留的原始来源 · 已归档", style = MaterialTheme.typography.bodySmall)
            Choices(listOf("题目", "我的过程", "错因分析", "学习记录"), tab) { tab = it }
            }
            when(tab) {
                "题目" -> {
                    block("body") {
                    if (item.needsCheck) SmallTag("待核验 · 请对照原图")
                    if (item.uncertainty.isNotBlank()) Text(item.uncertainty, style = MaterialTheme.typography.bodySmall)
                    SheetCard(if (item.kind == ItemKind.NOTE) "笔记正文" else "题干") { MathText(item.text.ifBlank { "原图已保存，等待整理。" }) }
                    }
                    items(itemLinks, key = { it.mediaId + it.role }, contentType = { "media" }) { link ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Card(onClick = { zoom = link.mediaId }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            AsyncImage(vm.repo.mediaFile(link.mediaId), "原图，点击放大", Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 320.dp))
                            Text("${when(link.role) { MediaRole.QUESTION -> "题干 / 附图"; MediaRole.WORK -> "学生原始作答"; MediaRole.ANNOTATION -> "教师批注" }} · 点击放大", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        ExpandSection("图片角色", "选择学生过程或教师批注可提高分析准确性") {
                            Choices(listOf("题干", "作答", "批注"), when(link.role) { MediaRole.QUESTION -> "题干"; MediaRole.WORK -> "作答"; else -> "批注" }) { value -> vm.action {
                                vm.repo.change { current -> current.copy(links = current.links.map { if (it == link) it.copy(role = when(value) { "作答" -> MediaRole.WORK; "批注" -> MediaRole.ANNOTATION; else -> MediaRole.QUESTION }) else it }.distinct()) }
                            } }
                        }
                    }
                    }
                    block("details") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton(edit) { Text("编辑题干") }; TextButton(pick) { Text("追加图片") }; TextButton(camera) { Text("拍照追加") } }
                    if (index.rows[item.id]?.points.orEmpty().isNotEmpty()) SheetCard("涉及的知识") {
                        index.rows[item.id]?.points.orEmpty().forEach { p -> TextButton({ topic(p.id) }) { Text("${p.name} →") } }
                    }
                    if (item.generated) SheetCard("AI 生成 · ${item.verification}") {
                        Text(item.trainingGoal)
                        TextButton({ answer = !answer }) { Text(if (answer) "收起答案" else "查看参考答案与复核") }
                        AnimatedVisibility(answer, enter = fadeIn(tween(if (LocalReduceMotion.current) 0 else 180)), exit = fadeOut(tween(if (LocalReduceMotion.current) 0 else 150))) {
                            Column { MathText(item.answer); MathText(item.checkReport) }
                        }
                        if (item.verification != "用户已核验") TextButton({ vm.action { vm.repo.change { it.saveItem(item.copy(verification = "用户已核验")) } } }) { Text("我已核验，可加入复习") }
                    }
                    ExpandSection("资料关系与管理", "来源 / 关联 / 拆并 / 删除") {
                        if (item.originalText.isNotBlank() && item.originalText != item.text) MathText("原始输入：\n${item.originalText}")
                        item.sourceIds.forEach { id -> TextButton({ open(id) }) { Text("原始来源：${s.item(id).title}") } }
                        (item.relatedIds + s.items.filter { item.id in it.relatedIds }.map { it.id }).distinct().forEach { id -> TextButton({ open(id) }) { Text("关联：${s.item(id).title}") } }
                        if (!item.archived) Row { TextButton({ operation = "split" }) { Text("拆分") }; TextButton({ operation = "merge" }) { Text("合并") } }
                        TextButton({ deleting = true }) { Text("删除资料", color = MaterialTheme.colorScheme.error) }
                    }
                }
                }
                "我的过程" -> block("work") {
                    SheetCard("学生原始作答") { MathText(item.work.ifBlank { "还没有作答过程。记录原始尝试或卡在哪一步，有助于区分错因。" }); TextButton(edit) { Text("补充 / 修正过程") } }
                    if (item.annotation.isNotBlank()) SheetCard("教师批注 / 更正") { MathText(item.annotation) }
                }
                "错因分析" -> block("analysis") { AnalysisPanel(vm, s, item, tasks) }
                else -> {
                    block("learning-actions", extras)
                    items(events, key = { it.id }, contentType = { "event" }) { event -> SheetCard("${event.kind.label()} · ${event.origin.label()}") {
                        Text(event.detail); Text(dateLabel(event.time), style = MaterialTheme.typography.bodySmall); EventActions(vm, s, event)
                    } }
                }
            }
        } }
        Surface(tonalElevation = 2.dp) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ vm.ai.chat(TaskKind.HINT, item.id, "只给一点提示"); chat() }) { Text("一点提示") }
                TextButton({ vm.ai.chat(TaskKind.EXPLAIN, item.id, "请完整讲解"); chat() }) { Text("完整讲解") }
                TextButton(chat) { Text("继续讨论 →") }
            }
        }
    }
    if (deleting) Confirm("删除资料？", "将删除此条目和相关讨论、学习事件及记忆。拆并来源若仍被引用会受到保护。", { deleting = false }) {
        vm.action { vm.repo.change { it.deleteItem(item.id) }; deleting = false; deleted() }
    }
    if (operation.isNotEmpty()) ModalBottomSheet(onDismissRequest = { operation = ""; preview = false }) {
        LazyPage {
            block("heading") {
            Text(if (operation == "split") "拆分资料" else "合并资料", style = MaterialTheme.typography.titleLarge)
            Text("原条目会归档，原图及文字保留。新条目不会继承学习能力判断。")
            if (operation == "split") {
                Text("每条正文之间用单独一行 --- 分隔；每条的首行作为标题。")
                Field(splitText, "第一条\n正文\n---\n第二条\n正文", { splitText = it; preview = false }, 6)
            }
            }
            if (operation != "split") items(index.sortedRows.filter { it.item.id != item.id }, key = { it.item.id }, contentType = { "selection" }) { row ->
                val other = row.item
                Row { Checkbox(other.id in mergeIds, { mergeIds = if (it) mergeIds + other.id else mergeIds - other.id; preview = false }); Text(other.title, Modifier.padding(top = 12.dp)) }
            }
            block("confirm") {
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
