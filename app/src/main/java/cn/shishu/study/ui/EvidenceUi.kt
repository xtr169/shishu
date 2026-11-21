package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

@Composable fun AnalysisPanel(vm: StudyViewModel, s: Snapshot, item: Item, tasks: () -> Unit) {
    val openReview = LocalOpenReview.current
    val analysis = s.analyses.lastOrNull { it.itemId == item.id && it.inputVersion == item.inputVersion && it.sourceCurrent(s) }
    val task = s.tasks.filter { it.itemId == item.id && it.kind == TaskKind.ORGANIZE }.maxByOrNull { it.createdAt }
    var correction by remember { mutableStateOf(false) }; var reason by remember { mutableStateOf("") }
    val note = item.collection == ItemCollection.NOTE
    SheetCard(if (note) "笔记整理" else "知识识别与错因") {
        if (task != null) { Text(task.status.label(), color = MaterialTheme.colorScheme.secondary); if (task.error.isNotBlank()) Text(task.error, style = MaterialTheme.typography.bodySmall) }
        if (analysis == null && s.analyses.any { it.itemId == item.id }) Text("资料已更新，旧分析已失效；离开收录页后按完整新输入重新分析。", color = MaterialTheme.colorScheme.tertiary)
        if (analysis == null) Text(if (note) "例题和作答可一起收进笔记。整理笔记不会推断错因或记录掌握表现。"
            else if (item.work.isBlank()) "补充原始作答或卡点后，才能分析具体错因。" else "已有作答过程，可以进行有依据的分析。")
        else {
            Text(analysis.pendingReason, style = MaterialTheme.typography.bodySmall)
            analysis.errors.forEach { error ->
                HorizontalDivider()
                Text("${error.category.label()} · ${error.knowledge}", style = MaterialTheme.typography.titleSmall)
                Text("原文依据：${error.quote}")
                if (error.confidence == Confidence.PENDING) Text("待核验 · 不作为新的有效错误证据", color = MaterialTheme.colorScheme.tertiary)
                Text("AI 推断：${error.explanation}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (analysis.segments.isNotEmpty()) ExpandSection("图片角色与来源", "同图可含多个片段，人工修订请进入编辑") {
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(analysis.segments, key = { it.id }, contentType = { "source-segment" }) { segment ->
                    Column {
                    Text("图${s.links.filter { it.itemId == item.id }.indexOfFirst { it.mediaId == segment.mediaId } + 1} · ${segment.role.label()} · ${segment.author.label()} · ${segment.problemIndex?.plus(1)?.let { "第${it}题" } ?: "题目归属待核验"}", style = MaterialTheme.typography.labelMedium)
                    MathText(segment.text); Text(segment.attribution.ifBlank { "归属依据不足，不能作错误证据" }, style = MaterialTheme.typography.bodySmall)
                }
            }
                } }
            if (analysis.extractedWork.isNotBlank()) ExpandSection("提取的学生过程", "请对照原图核验") { MathText(analysis.extractedWork) }
            if (analysis.extractedAnnotation.isNotBlank()) ExpandSection("提取的批注", "不作为学生原始错误") { MathText(analysis.extractedAnnotation) }
            Button({ openReview(item.id, null, analysis.id) }) { Text("和AI核对 / 局部修订") }
            if (!note || analysis.errors.isNotEmpty()) TextButton({ correction = true }) { Text("修订：这些归因不成立") }
        }
        Row {
            if (task == null || task.status in setOf(TaskStatus.CANCELLED, TaskStatus.STALE)) TextButton({ vm.ai.analyze(item.id) }) { Text("整理 / 重新分析") }
            if (task?.status == TaskStatus.NEEDS_CONFIRMATION) TextButton({ openReview(item.id, task.id, null) }) { Text("和AI核对待确认结果") }
            TextButton(tasks) { Text(if (task?.status == TaskStatus.NEEDS_CONFIRMATION) "预览并确认结果" else "查看后台任务") }
        }
        if (s.analyses.any { it.itemId == item.id && it.inputVersion != item.inputVersion })
            TextButton(tasks) { Text("查看历史分析（任务中的原始回应）") }
        Text("收题不会公布答案。数学判断和图片识别仍需核对。", style = MaterialTheme.typography.bodySmall)
    }
    if (correction && analysis != null) AlertDialog(onDismissRequest = { correction = false }, title = { Text("修订错因分析") }, text = { Field(reason, "修订依据（将排除本次归因证据）", { reason = it }, 3) },
        confirmButton = { TextButton({ vm.action { vm.repo.change { AnalysisPipeline.dismiss(it, analysis.id, reason) }; correction = false } }) { Text("确认修订") } },
        dismissButton = { TextButton({ correction = false }) { Text("取消") } })
}
