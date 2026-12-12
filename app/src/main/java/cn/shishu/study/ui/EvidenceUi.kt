package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable fun TopicSelection(s: Snapshot, itemId: String, selected: List<String>, change: (List<String>) -> Unit) {
    val points = LocalLibrary.current.index.rows[itemId]?.points.orEmpty().filter { it.type != KnowledgeType.METHOD }
    if (points.isEmpty()) Text("此题还没有知识关联，记录将保留在本题。", style = MaterialTheme.typography.bodySmall)
    else {
        Text("本次实际检验了哪些知识？可不选", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            points.forEach { p -> FilterChip(p.id in selected, { change(if (p.id in selected) selected - p.id else selected + p.id) }, label = { Text(p.name) }) }
        }
    }
}

@Composable fun EventActions(vm: StudyViewModel, s: Snapshot, event: LearningEvent) {
    var edit by remember { mutableStateOf(false) }; var removing by remember { mutableStateOf(false) }; var exclude by remember { mutableStateOf(false) }
    var detail by remember(event.id) { mutableStateOf(event.detail) }; var kind by remember(event.id) { mutableStateOf(event.kind) }
    var topics by remember(event.id) { mutableStateOf(event.topicIds) }
    if (event.excluded || event.id in s.preferences.suppressedEventIds) Text("已排除，不用于画像或复习", style = MaterialTheme.typography.bodySmall)
    else Row {
        TextButton({ edit = true }) { Text("修订") }; TextButton({ exclude = true }) { Text("排除来源") }; TextButton({ removing = true }) { Text("删除") }
    }
    if (exclude) Confirm("排除此证据？", "知识判断、记忆及总结将重新计算，原始资料保留。", { exclude = false }) {
        vm.action { vm.repo.change { Learning.excludeEvent(it, event.id) }; exclude = false }
    }
    if (removing) Confirm("删除此学习事件？", "相关判断会失效，旧任务不能重新生成此事件。", { removing = false }) {
        vm.action { vm.repo.change { Assessments.removeEvent(it, event.id) }; removing = false }
    }
    if (edit) AlertDialog(onDismissRequest = { edit = false }, title = { Text("修订学习证据") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(detail, "实际表现和依据", { detail = it }, 3)
            Choices(EvidenceKind.entries.map { it.label() }, kind.label()) { value -> kind = EvidenceKind.entries.first { it.label() == value } }
            TopicSelection(s, event.itemId, topics) { topics = it }
        }
    }, confirmButton = { TextButton({ vm.action { vm.repo.change { Assessments.reviseEvent(it, event.id, topics, kind, detail) }; edit = false } }) { Text("保存修订") } },
        dismissButton = { TextButton({ edit = false }) { Text("取消") } })
}

@Composable fun ErrorAttributionCard(vm: StudyViewModel, s: Snapshot, item: Item) {
    if (item.collection != ItemCollection.WRONG) return
    var edit by remember(item.id) { mutableStateOf<Pair<ErrorAttribution, Boolean>?>(null) }
    val rows = key(s, item.id) { backgroundValue<List<ErrorAttribution>?>(null, s, item.id) { ErrorAttributions.forItem(s, item.id) } }
    SheetCard("可能的错因") {
        when {
            rows == null -> Text("正在本机核对作答来源…")
            rows.isEmpty() -> Text("未在本题的原始作答中找到有依据的错因。这不代表已经判定全对。")
            else -> rows.forEach { row -> key(row.fieldId) {
                Text("${row.category.label()} · ${row.knowledge}", style = MaterialTheme.typography.titleSmall)
                Text(when (row.origin) { ReviewOrigin.USER_PROVIDED -> "AI 推测 · 你已修订"; ReviewOrigin.USER_REVIEWED_AI -> "AI 推测 · 已逐项核对"; else -> "AI 推测 · 待你核对" }, color = MaterialTheme.colorScheme.primary)
                Text("你的过程第 ${row.lineNumber} 行 · ${if (row.image == null) "文字作答" else "本题图片转录"}", style = MaterialTheme.typography.labelMedium)
                SelectionContainer { Text(row.line.takeIf { it.length <= 2000 } ?: row.quote) }
                Text("对照原文：${row.condition}", style = MaterialTheme.typography.bodySmall)
                Text(row.explanation)
                Row { TextButton({ edit = row to false }) { Text("修订") }; TextButton({ edit = row to true }) { Text("不成立") } }
            } }
        }
    }
    edit?.let { (row, reject) -> AttributionDialog(vm, row, reject, rows, close = { edit = null }) }
}

@Composable private fun AttributionDialog(vm: StudyViewModel, row: ErrorAttribution, reject: Boolean, rows: List<ErrorAttribution>?, close: () -> Unit) {
    val operation = remember(row, reject) { newId() }
    var explanation by remember(operation) { mutableStateOf(row.explanation) }; var category by remember(operation) { mutableStateOf(row.category) }
    val current = rows?.contains(row) == true
    AlertDialog(onDismissRequest = close, title = { Text(if (reject) "这条归因不成立？" else "修订这条错因") }, text = {
        if (!current) Text(if (rows == null) "正在复核本地来源…" else "作答或归因已更新，本次不会覆盖。请关闭后核对当前行。") else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("第 ${row.lineNumber} 行：「${row.quote}」")
            if (reject) Text("只撤回这条归因及其已获准的学习证据。保留原始作答和其他行。") else {
                Choices(ErrorCategory.entries.map { it.label() }, category.label()) { label -> category = ErrorCategory.entries.first { it.label() == label } }
                Field(explanation, "你的解释", { if (it.length <= 2000) explanation = it }, 3)
                Text("只改本条，不新增学习记录，也不发送给模型。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = { TextButton(onClick = { vm.action { vm.repo.change {
        if (reject) ErrorFeedback.reject(it, row, operation) else ErrorFeedback.revise(it, row, category, explanation, operation)
    }; close() } }, enabled = current && (reject || explanation.isNotBlank())) { Text(if (reject) "确认撤回" else "保存修订") } },
        dismissButton = { TextButton(close) { Text("关闭") } })
}

@Composable fun AnalysisPanel(vm: StudyViewModel, s: Snapshot, item: Item, tasks: () -> Unit) {
    val openReview = LocalOpenReview.current
    val analysis = s.analyses.lastOrNull { it.itemId == item.id && it.inputVersion == item.inputVersion && it.sourceCurrent(s) }
    val intake=LocalLibrary.current.intakes[item.id];val go=LocalStudyOpen.current
    val task=s.tasks.singleOrNull { it.id==intake?.receipt?.taskId }
    var correction by remember { mutableStateOf(false) }; var reason by remember { mutableStateOf("") }
    val note = item.collection == ItemCollection.NOTE
    ErrorAttributionCard(vm, s, item)
    SheetCard(if (note) "笔记整理" else "整理与核对记录") {
        if(intake!=null)Text(intake.summary)
        if (analysis == null && s.analyses.any { it.itemId == item.id }) Text("资料已更新，旧分析已失效；重新完成收录时才按授权整理。", color = MaterialTheme.colorScheme.tertiary)
        if (analysis == null) Text(if (note) "例题和作答可一起收进笔记。整理笔记不会推断错因或记录掌握表现。"
            else if (item.collection == ItemCollection.SAVED) "收藏只整理资料，不推断学生错误。" else "暂无逐项核对记录。")
        else {
            Text(analysis.pendingReason, style = MaterialTheme.typography.bodySmall)
            Button({ openReview(item.id, null, analysis.id) }) { Text("和AI核对 / 局部修订") }
            if (analysis.errors.isNotEmpty() && s.receipts.none { it.taskId == analysis.taskId }) TextButton({ correction = true }) { Text("排除这次历史分析的归因") }
        }
        Row {
            s.dialogues.find { d -> task!=null && d.sourceTaskId==task.id }?.let { d -> TextButton({go(Place.DIALOGUE,d.id)}){Text("逐项反馈")} }
            TextButton(tasks) { Text("整理进度") }
        }
        if (s.analyses.any { it.itemId == item.id && it.inputVersion != item.inputVersion })
            TextButton(tasks) { Text("查看历史分析（任务中的原始回应）") }
        Text("收题不会公布答案。数学判断和图片识别仍需核对。", style = MaterialTheme.typography.bodySmall)
    }
    if (correction && analysis != null) AlertDialog(onDismissRequest = { correction = false }, title = { Text("修订错因分析") }, text = { Field(reason, "修订依据（将排除本次归因证据）", { reason = it }, 3) },
        confirmButton = { TextButton({ vm.action { vm.repo.change { AnalysisPipeline.dismiss(it, analysis.id, reason) }; correction = false } }) { Text("确认修订") } },
        dismissButton = { TextButton({ correction = false }) { Text("取消") } })
}

internal fun ReadingList.AnalysisSources(s: Snapshot, item: Item) {
    val analysis = s.analyses.lastOrNull { it.itemId == item.id && it.inputVersion == item.inputVersion && it.sourceCurrent(s) } ?: return
    if (analysis.segments.isNotEmpty()) gate("segments:${analysis.id}", "图片角色与来源", "同图可含多个片段，人工修订请进入编辑") {
        val links = s.links.filter { it.itemId == item.id }
        cards.items(analysis.segments, key = { "segment:${it.id}" }, title = { segment ->
            "图${links.indexOfFirst { it.mediaId == segment.mediaId } + 1} · ${segment.role.label()} · ${segment.author.label()} · ${segment.problemIndex?.plus(1)?.let { "第${it}题" } ?: "题目归属待核验"}"
        }) { segment ->
            body(segment.text, readerSource("segment", item.id, analysis.id, segment.id, segment.author.name, segment.problemIndex?.toString()))
            section { Text(segment.attribution.ifBlank { "归属依据不足，不能作错误证据" }, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (analysis.extractedWork.isNotBlank()) gate("work:${analysis.id}", "提取的学生过程", "请对照原图核验") {
        card("extracted:${analysis.id}", "学生过程") { body(analysis.extractedWork, readerSource("analysis", item.id, analysis.id, "work")) }
    }
    if (analysis.extractedAnnotation.isNotBlank()) gate("annotation:${analysis.id}", "提取的批注", "不作为学生原始错误") {
        card("annotations:${analysis.id}", "教师批注") { body(analysis.extractedAnnotation, readerSource("analysis", item.id, analysis.id, "annotation")) }
    }
}
