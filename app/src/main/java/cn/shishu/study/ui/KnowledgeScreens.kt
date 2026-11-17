package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable fun KnowledgeScreen(vm: StudyViewModel, s: Snapshot, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }; var editing by remember { mutableStateOf<KnowledgePoint?>(null) }
    val index = LocalLibrary.current.index
    val groups = backgroundValue(emptyMap<String, List<KnowledgePoint>>(), index, query) { index.knowledge(query) }
    val points = remember(groups) { groups.values.flatten() }
    val counts = backgroundValue(emptyMap<TopicState, Int>(), points, index) { points.groupingBy { index.assessments.getValue(it.id).state }.eachCount() }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("让每个卡点，有处可寻", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("搜索知识或章节") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = MaterialTheme.shapes.large, singleLine = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (s.preferences.memoryEnabled) "按学习证据判断，随新表现更新" else "记忆已关闭 · 仍可整理知识", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton({ editing = KnowledgePoint(name = "", source = "用户建立") }) { Text("新建") }
        }
        if (s.preferences.memoryEnabled && points.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            counts.forEach { (state, count) -> SmallTag("${state.label()} $count", state == TopicState.CONSOLIDATE) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (points.isEmpty()) item { EmptyState("知识会从资料中生长", "整理题目后会关联到独立知识条目，也可以手动建立。涉及某知识不代表薄弱。") }
            groups.forEach { (chapter, group) ->
                item(key = "chapter:$chapter", contentType = "chapter") { Text(chapter, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary) }
                items(group, key = { it.id }, contentType = { "knowledge" }) { point ->
                    val a = index.assessments.getValue(point.id)
                    Card(onClick = { open(point.id) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(point.name, style = MaterialTheme.typography.titleMedium)
                            Text("${index.related[point.id].orEmpty().size} 份关联资料 · ${if (s.preferences.memoryEnabled) a.state.label() else "画像已关闭"}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    editing?.let { p -> KnowledgeEditor(p, { editing = null }) { edited -> vm.action { vm.repo.change { Knowledge.edit(it, edited) }; editing = null; open(edited.id) } } }
}

@Composable fun KnowledgeDetail(vm: StudyViewModel, s: Snapshot, point: KnowledgePoint, openItem: (String) -> Unit) {
    var tab by rememberSaveable(point.id) { mutableStateOf("概述") }; var edit by remember { mutableStateOf(false) }
    val index = LocalLibrary.current.index
    val assessment = index.assessments[point.id] ?: return
    LazyPage {
        block("heading") {
        Text(point.chapter, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
        Text(point.name, style = MaterialTheme.typography.headlineMedium)
        Choices(listOf("概述", "相关资料", "个人表现"), tab) { tab = it }
        }
        when(tab) {
            "概述" -> block("overview") {
                SheetCard("概念与适用条件") {
                    MathText(point.concept.ifBlank { "尚未补充概念正文" })
                    if (point.conditions.isNotBlank()) MathText("适用条件：${point.conditions}")
                    Text("${point.source} · ${if (point.confidence == Confidence.CONFIRMED) "已确认" else "待核验"}", style = MaterialTheme.typography.bodySmall)
                }
                if (point.methods.isNotBlank()) SheetCard("常用方法") { MathText(point.methods) }
                if (point.pitfalls.isNotBlank()) SheetCard("易错点") { MathText(point.pitfalls) }
                if (point.aliases.isNotEmpty()) Text("别名：${point.aliases.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                TextButton({ edit = true }) { Text("编辑知识内容 / 章节 / 别名") }
            }
            "相关资料" -> {
                val related = index.related[point.id].orEmpty()
                if (related.isEmpty()) block("empty") { EmptyState("还没有关联资料", "在题目编辑中添加此知识名称即可关联。") }
                related.groupBy { it.item.collection }.forEach { (collection, items) ->
                    block("collection:$collection") { Text(collection.label(), style = MaterialTheme.typography.titleMedium) }
                    items(items, key = { it.item.id }, contentType = { "item" }) { ItemCard(it.item) { openItem(it.item.id) } }
                }
            }
            else -> {
                if (!s.preferences.memoryEnabled) block("disabled") { EmptyState("个性化记忆已关闭", "当前题仍可识别和分析；这里不构建跨题画像。") }
                else {
                    block("assessment") { SheetCard(assessment.state.label()) {
                        Text(assessment.reason); Text(assessment.recentChange, color = MaterialTheme.colorScheme.secondary)
                        Text("${assessment.sampleCount} 道不同题 · ${assessment.evidenceIds.size} 条有效记录", style = MaterialTheme.typography.bodySmall)
                        assessment.latestVerification?.let { Text("最近独立记录 ${dateLabel(it)}", style = MaterialTheme.typography.bodySmall) }
                    }
                    }
                    items(index.eventsByTopic[point.id].orEmpty().sortedByDescending { it.time }, key = { it.id }, contentType = { "evidence" }) { event ->
                        SheetCard("${event.kind.label()} · ${event.origin.label()}") {
                            Text(event.detail); Text(dateLabel(event.time), style = MaterialTheme.typography.bodySmall)
                            TextButton({ openItem(event.itemId) }) { Text("核对来源：${s.item(event.itemId).title}") }
                            EventActions(vm, s, event)
                        }
                    }
                }
            }
        }
    }
    if (edit) KnowledgeEditor(point, { edit = false }) { edited -> vm.action { vm.repo.change { Knowledge.edit(it, edited) }; edit = false } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun KnowledgeEditor(original: KnowledgePoint, close: () -> Unit, save: (KnowledgePoint) -> Unit) {
    var p by remember(original.id) { mutableStateOf(original) }; var aliases by remember { mutableStateOf(original.aliases.joinToString("，")) }
    ModalBottomSheet(onDismissRequest = close) {
        Page {
            Text("编辑知识", style = MaterialTheme.typography.titleLarge)
            Field(p.name, "规范名称", { p = p.copy(name = it) }); Field(p.chapter, "章节", { p = p.copy(chapter = it) })
            Field(aliases, "别名（精确匹配，逗号分隔）", { aliases = it })
            Field(p.concept, "概念", { p = p.copy(concept = it) }, 3); Field(p.conditions, "适用条件", { p = p.copy(conditions = it) }, 2)
            Field(p.methods, "常用方法", { p = p.copy(methods = it) }, 2); Field(p.pitfalls, "易错点", { p = p.copy(pitfalls = it) }, 2)
            Field(p.source, "内容来源", { p = p.copy(source = it) })
            Row { Checkbox(p.confidence == Confidence.CONFIRMED, { p = p.copy(confidence = if (it) Confidence.CONFIRMED else Confidence.PENDING) }); Text("我已核对这些知识内容", Modifier.padding(top = 12.dp)) }
            Button({ save(p.copy(aliases = tags(aliases))) }, Modifier.fillMaxWidth()) { Text("保存知识") }
        }
    }
}
