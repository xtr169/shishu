package cn.shishu.study.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

@Composable fun BackgroundSettings() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    SheetCard("后台运行") {
        Text("已发起任务可在离开页面后处理。无任务时不常驻服务；系统强行停止或省电限制可能中断，重开后会核对并恢复未完成阶段。", style = MaterialTheme.typography.bodySmall)
        Text(if (allowed) "处理通知已允许，可查看进度并取消" else "通知未允许：通知栏可能不可见，系统仍可能在活动应用中显示前台服务。请在应用内查看任务状态。", style = MaterialTheme.typography.bodySmall)
        if (!allowed) TextButton({
            if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("允许处理通知") }
        TextButton({ context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("打开系统应用设置（电池 / 通知）") }
        Text("不会自动修改省电策略。强行停止后通常需手动再次打开。", style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun TaskScreen(vm: StudyViewModel, s: Snapshot, openItem: (String) -> Unit) {
    var showFinished by remember { mutableStateOf(false) }
    Page {
        Text("每一步，都有记录", style = MaterialTheme.typography.headlineSmall)
        Text("未完成的网络阶段可能重发并再次计费；已保存的阶段会复用。每个网络阶段最多自动尝试 3 次，不支持逐 token 续传。", style = MaterialTheme.typography.bodySmall)
        BackgroundSettings()
        Row { Switch(showFinished, { showFinished = it }); Text("显示完成与已取消任务", Modifier.padding(12.dp)) }
        val tasks = s.tasks.filter { showFinished || it.status !in TaskQueue.terminal }.sortedByDescending { it.createdAt }
        if (tasks.isEmpty()) EmptyState("当前没有待处理任务", "可以安心离开。原始资料和已保存的进度都在本机。")
        tasks.forEach { task ->
            SheetCard("${task.kind.label()} · ${task.status.label()}") {
                task.itemId?.let { id -> TextButton({ openItem(id) }) { Text(s.item(id).title.ifBlank { "查看原始资料" }) } }
                Text("${task.stage.label()} · 本阶段 ${task.attempts}/${task.maxAttempts} 次 · 输入 v${task.inputVersion}", style = MaterialTheme.typography.bodySmall)
                if (task.status == TaskStatus.RUNNING) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (task.error.isNotBlank()) Text(task.error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (task.status == TaskStatus.NEEDS_CONFIRMATION) {
                    val p = remember(task.artifact) { runCatching { AnalysisPipeline.parse(task.artifact) }.getOrNull() }
                    p?.let { preview ->
                        Text("请核对题干、学生原始过程与教师批注。多题确认后会拆分，原始页面保留。", style = MaterialTheme.typography.bodySmall)
                        preview.items.forEach { Text(it.title, style = MaterialTheme.typography.titleMedium); MathText(it.text); if (it.uncertainty.isNotBlank()) Text("待核验：${it.uncertainty}") }
                        if (preview.extractedWork.isNotBlank()) MathText("学生原始过程：\n${preview.extractedWork}")
                        if (preview.extractedAnnotation.isNotBlank()) MathText("教师批注：\n${preview.extractedAnnotation}")
                        preview.errors.forEach { Text("候选 ${it.category.label()} · ${it.knowledge}\n引用：${it.quote}\n推断：${it.explanation}") }
                        Button({ vm.action { vm.repo.change { AnalysisPipeline.confirm(it, task.id) } } }) { Text("已对照原图，确认归档") }
                    }
                }
                if (task.status == TaskStatus.COMPLETED && task.artifact.isNotBlank() && task.kind == TaskKind.VARIANT) {
                    val variant = remember(task.artifact) { runCatching { StructuredOutput.variant(task.artifact) }.getOrNull() }
                    variant?.let { value ->
                        Text("AI 生成 · 待人工核验", style = MaterialTheme.typography.labelMedium)
                        Text(value.trainingGoal); MathText(value.text)
                        ExpandSection("参考答案与模型复核", "默认折叠，复核不保证正确") { MathText(value.answer); MathText(task.checkArtifact) }
                        if (TaskQueue.validInput(s, task)) TextButton({ vm.action { vm.repo.change { TaskResults.saveVariant(it, task.id) }; openItem(TaskResults.variantItemId(task.id)) } }) { Text("确认保存为待核验练习") }
                        else Text("来源已修改，旧结果仅供查看，请重新生成。", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (task.status == TaskStatus.COMPLETED && task.artifact.isNotBlank() && task.kind == TaskKind.MEMORY) {
                    val candidate = runCatching { StructuredOutput.memory(task.artifact, s) }.getOrNull()
                    if (candidate != null && TaskQueue.validInput(s, task)) {
                        Text(candidate.text)
                        TextButton({ vm.action { vm.repo.change { TaskResults.acceptMemory(it, task.id) } } }) { Text("确认保存记忆候选") }
                    } else Text("候选来源已失效，不能保存。")
                }
                s.messages.find { it.id == task.responseId && it.text.isNotBlank() }?.let { message ->
                    ExpandSection("已保存的回应", message.status) { MathText(message.text, streaming = message.status != "完成") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.status in TaskQueue.runnable + setOf(TaskStatus.RUNNING, TaskStatus.WAITING_CONFIG))
                        TextButton({ vm.action { vm.scheduler.stop(task.id, true) } }) { Text("暂停") }
                    if (task.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED, TaskStatus.INTERRUPTED, TaskStatus.WAITING_CONFIG))
                        TextButton({ vm.action { vm.repo.change { TaskQueue.retry(it, task.id) } } }) { Text("重试（可能计费）") }
                    if (task.status !in TaskQueue.terminal) TextButton({ vm.action { vm.scheduler.stop(task.id) } }) { Text("取消任务") }
                    if (task.status in setOf(TaskStatus.CANCELLED, TaskStatus.STALE)) TextButton({ vm.action { vm.repo.change { TaskQueue.enqueue(it, task.kind, task.itemId, task.request) } } }) { Text("重新发起") }
                }
            }
        }
    }
}
