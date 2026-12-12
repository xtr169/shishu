package cn.shishu.study.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
@Composable fun LibraryScreen(s: Snapshot, location: LibraryLocation, search: (SearchFilter,Int)->Unit, anchor: (SearchFilter,Int,Int,Int)->Unit, open: (String) -> Unit, add: () -> Unit) {
    val criteria=location.criteria;val days=location.days
    var filter by rememberSaveable { mutableStateOf(false) }
    val index = LocalLibrary.current.index
    val results = key(index,criteria,days){backgroundValue<List<ItemRow>?>(null,index,criteria,days){index.search(location.search(now()))}}
    val position=remember(criteria,days){LazyListState(location.first,location.offset)}
    val saveAnchor by rememberUpdatedState(anchor)
    LaunchedEffect(position,results) { if(!results.isNullOrEmpty()) snapshotFlow {
        if(position.layoutInfo.totalItemsCount>0 && !position.isScrollInProgress) position.firstVisibleItemIndex to position.firstVisibleItemScrollOffset else null
    }.collect { saved -> saved?.let { saveAnchor(criteria,days,it.first,it.second) } } }
    Column(Modifier.padding(horizontal = 20.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(criteria.query, { search(criteria.copy(query=it),days) }, Modifier.fillMaxWidth(), placeholder = { Text("搜索题干、知识或笔记") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = MaterialTheme.shapes.large, singleLine = true)
        Choices(listOf(null) + ItemCollection.entries, criteria.collection, { it?.label ?: "全部" }) { search(criteria.copy(collection=it),days) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ filter = true }) { Text("组合筛选 · ${results?.size ?: "…"} 条") }
            Button(add) { Text("新建资料") }
        }
        if(results==null || index.items.isEmpty() && s.items.isNotEmpty()) Text("正在读取本地索引…")
        else LazyColumn(state=position,verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            if(index.sortedRows.isEmpty()) item { SheetCard("题库还是空的"){Text("拍一道题，或先记下课堂笔记。");TextButton(add){Text("收录第一份资料")}} }
            else if(results.isEmpty()) item {SheetCard("没有匹配的资料"){TextButton({search(SearchFilter(),0)}){Text("清除筛选")}}}
            items(results.orEmpty(), key = { it.item.id }, contentType = { "item" }) { row -> ItemCard(row.item) { open(row.item.id) } }
        }
    }
    if (filter) ModalBottomSheet(onDismissRequest = { filter = false }) {
        Page {
            Text("组合筛选", style = MaterialTheme.typography.titleLarge)
            Field(criteria.knowledge, "知识点", { search(criteria.copy(knowledge=it),days) }); Field(criteria.method, "方法", { search(criteria.copy(method=it),days) })
            Text("资料来源")
            Choices(listOf("全部") + Captures.sources, criteria.source.ifBlank { "全部" }) { search(criteria.copy(source=if(it=="全部") "" else it),days) }
            Text("收录原因")
            Choices(listOf("全部") + Captures.reasons, criteria.reason.ifBlank { "全部" }) { search(criteria.copy(reason=if(it=="全部") "" else it),days) }
            Choices(listOf(null)+LearningState.entries,criteria.state,{it?.label() ?: "全部"}){search(criteria.copy(state=it),days)}
            Choices(listOf("全部日期", "近 7 天", "近 30 天"), when(days) { 7 -> "近 7 天"; 30 -> "近 30 天"; else -> "全部日期" }) {
                search(criteria,when(it) { "近 7 天" -> 7; "近 30 天" -> 30; else -> 0 })
            }
            Button({ filter = false }, Modifier.fillMaxWidth()) { Text("查看结果") }
            TextButton({ search(SearchFilter(),0) }) { Text("清除全部筛选") }
        }
    }
}

@Composable private fun TranscriptInfo(item: Item, kind: ReviewKind, source: TranscriptSource?) {
    val label = remember(item, kind) { item.transcriptLabel(kind) }
    if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium)
    val go = LocalStudyOpen.current
    source?.receiptId?.let { id ->
        val count = source.pieces.size
        TextButton({ go(Place.RECEIPT, id) }) { Text(if (count > 0) "看这 $count 段的原页与核对记录" else "查看来源回执") }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun DetailScreen(vm: StudyViewModel, s: Snapshot, item: Item, open: (String) -> Unit,
    edit: () -> Unit, pick: () -> Unit, camera: () -> Unit, deleted: () -> Unit, topic: (String) -> Unit,
    tasks: () -> Unit, chat: () -> Unit, extras: @Composable ColumnScope.() -> Unit = {}) {
    var deleting by remember { mutableStateOf(false) }; var operation by remember { mutableStateOf("") }
    var splitText by remember { mutableStateOf("") }; var mergeIds by remember { mutableStateOf(listOf(item.id)) }
    var preview by remember { mutableStateOf(false) }; var zoom by remember { mutableStateOf<String?>(null) }
    val note = item.collection == ItemCollection.NOTE
    val bodyTab = if (note) "笔记" else "题目"
    val analysisTab = if (note) "整理结果" else "错因分析"
    var answer by rememberSaveable(item.id) { mutableStateOf(false) }; var tab by rememberSaveable(item.id, bodyTab) { mutableStateOf(bodyTab) }
    val index = LocalLibrary.current.index
    val itemLinks = index.links[item.id].orEmpty()
    val events = remember(s.events, item.id) { s.events.filter { it.itemId == item.id }.sortedByDescending { it.time } }
    val attempts = if (tab == "学习记录") visibleMethodAttempts(s, item.id) else emptyList()
    var attribution by remember(item.id) { mutableStateOf<Pair<ErrorAttribution, Boolean>?>(null) }
    val errors = if (item.collection == ItemCollection.WRONG && tab != "学习记录") key(s, item.id) {
        backgroundValue<List<ErrorAttribution>?>(null, s, item.id) { ErrorAttributions.forItem(s, item.id) }
    } else null
    attribution?.let { (row, reject) -> AttributionDialog(vm, row, reject, errors) { attribution = null } }
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { ReadingPage {
            block("heading") {
            Text(IntakeProjector.title(item,LocalLibrary.current.children[item.id]), style = MaterialTheme.typography.headlineSmall)
            Text("${item.collection.label} · 来源：${item.source} · 原因：${item.reason} · ${dateLabel(item.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            if (item.archived) Text("保留的原始来源 · 已归档", style = MaterialTheme.typography.bodySmall)
            Choices(listOf(bodyTab, "我的过程", analysisTab, "学习记录"), tab) { tab = it }
            }
            when(tab) {
                bodyTab -> {
                    block("receipt") { IntakeSummary(s,item,edit,open) }
                    if (item.needsCheck || item.uncertainty.isNotBlank()) block("uncertainty") {
                    if (item.needsCheck && item.currentIntakeId==null && item.sourceProblemIndex==null) SmallTag("待核验 · 请对照原图")
                    if (item.uncertainty.isNotBlank()) Text(item.uncertainty, style = MaterialTheme.typography.bodySmall)
                    }
                    if(item.text.isNotBlank()) ItemBodyReader(item)
                    ErrorAttributionCard(item, errors) { row, reject -> attribution = row to reject }
                    items(itemLinks, key = { it.mediaId + it.role }, contentType = { "media" }) { link ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Card(onClick = { zoom = link.mediaId }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            AsyncImage(index.media[link.effectiveMediaId ?: link.mediaId]?.let { java.io.File(vm.repo.mediaDir, it.file) }, "原图，点击放大", Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 320.dp))
                            Text("${link.role.label()} · 点击放大", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }

                    }
                    }
                    block("details") {
                    TextButton(edit) { Text(if (note) "编辑笔记" else "编辑资料") }
                    if (index.rows[item.id]?.points.orEmpty().isNotEmpty()) SheetCard("涉及的知识") {
                        index.rows[item.id]?.points.orEmpty().forEach { p -> TextButton({ topic(p.id) }) { Text("${p.name} →") } }
                    }
                    ExpandSection("需要辅导时", "提示、完整讲解或继续讨论") {
                        TextButton({vm.ai.chat(TaskKind.HINT,item.id,"只给一点提示");chat()}){Text("一点提示")}
                        TextButton({vm.ai.chat(TaskKind.EXPLAIN,item.id,"请完整讲解");chat()}){Text("完整讲解")}
                        TextButton(chat){Text("继续讨论")}
                    }
                    if (item.generated) SheetCard("AI 生成 · ${item.verification}") {
                        Text(item.trainingGoal)
                        TextButton({ answer = !answer }) { Text(if (answer) "收起答案" else "查看参考答案与复核") }
                        if (item.verification != "用户已核验") TextButton({ vm.action { vm.repo.change { it.saveItem(item.copy(verification = "用户已核验")) } } }) { Text("我已核验，可加入复习") }
                    }
                    }
                    if (item.generated && answer) card("answer:${item.id}", "参考答案与复核") {
                        body(item.answer, readerSource("item", item.id, "answer"))
                        body(item.checkReport, readerSource("item", item.id, "check"))
                    }
                    gate("manage:${item.id}", "资料关系与管理", "追加图片 / 来源 / 拆并 / 删除") {
                        block("add") { TextButton(pick) { Text("从相册追加图片") };TextButton(camera) { Text("拍照追加") } }
                        if (item.originalText.isNotBlank() && item.originalText != item.text) card("original:${item.id}", "原始输入") {
                            body(item.originalText, readerSource("item", item.id, "original"))
                        }
                        block("relations") {
                        item.sourceIds.forEach { id -> TextButton({ open(id) }) { Text("原始来源：${s.item(id).title}") } }
                        (item.relatedIds + s.items.filter { item.id in it.relatedIds }.map { it.id }).distinct().forEach { id -> TextButton({ open(id) }) { Text("关联：${s.item(id).title}") } }
                        if (!item.archived && LocalLibrary.current.intakes[item.id]?.revisionAnchor == null) Row { TextButton({ operation = "split" }) { Text("拆分") }; TextButton({ operation = "merge" }) { Text("合并") } }
                        TextButton({ deleting = true }) { Text("删除资料", color = MaterialTheme.colorScheme.error) }
                    }
                }
                }
                "我的过程" -> {
                    card("work:${item.id}", "我的过程") {
                        if (item.workSource != null || item.work.isNotEmpty()) section { TranscriptInfo(item, ReviewKind.WORK, item.workSource) }
                        body(item.work.ifBlank { "还没有作答过程。可补充原始尝试，也可以留空。" }, readerSource("item", item.id, "work"))
                        section { TextButton(edit) { Text("补充 / 修正过程") } }
                    }
                    ErrorAttributionCard(item, errors) { row, reject -> attribution = row to reject }
                    if (item.annotation.isNotBlank() || item.annotationSource != null) card("annotation:${item.id}", "教师批注") {
                        section { TranscriptInfo(item, ReviewKind.ANNOTATION, item.annotationSource) }
                        body(item.annotation.ifBlank { "未填入批注。" }, readerSource("item", item.id, "annotation"))
                    }
                }
                analysisTab -> {
                    ErrorAttributionCard(item, errors) { row, reject -> attribution = row to reject }
                    block("analysis") { AnalysisPanel(vm, s, item, tasks) }
                    AnalysisSources(s, item)
                }
                else -> {
                    block("method-actions") { MethodPanel(vm,s,item,attempts,topic) }
                    attempts.forEach { attempt -> MethodAttemptCard(vm, s, attempt, open) }
                    block("learning-actions", extras)
                    MemoryCandidate(vm, item, s, ai)
                    VariantPanel(vm, item, ai, open)
                    cards.items(events, key = { "event:${it.id}" }, title = { "${it.kind.label()} · ${it.origin.label()}" }) { event ->
                        body(event.detail, readerSource("event", event.id))
                        section { Text(dateLabel(event.time), style = MaterialTheme.typography.bodySmall); EventActions(vm, s, event) }
                    }
                }
            }
        } }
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
            AsyncImage(index.media[mediaId]?.let { java.io.File(vm.repo.mediaDir, it.file) }, "原始资料大图", Modifier.fillMaxWidth().height(440.dp).pointerInput(Unit) {
                detectTransformGestures { _, pan, zoomFactor, _ -> scale = (scale * zoomFactor).coerceIn(1f, 6f); x += pan.x; y += pan.y }
            }.graphicsLayer(scaleX = scale, scaleY = scale, translationX = x, translationY = y))
            TextButton({ zoom = null }) { Text("关闭") }
        } }
    } }
}
