package cn.shishu.study.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import kotlinx.coroutines.delay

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
@Composable fun TaskScreen(vm: StudyViewModel, s: Snapshot, openItem: (String) -> Unit, focus:String?=null) {
    val openReview = LocalOpenReview.current
    val manage=LocalOpenProposal.current;val go=LocalStudyOpen.current;val library=LocalLibrary.current
    var showFinished by remember { mutableStateOf(false) }
    val tasks = backgroundValue(emptyList<StudyTask>(), s.tasks, showFinished, focus) { s.tasks.filter { if(focus!=null) it.id==focus else showFinished || it.status !in TaskQueue.terminal }.sortedByDescending { it.createdAt } }
    val messages = remember(s.messages) { s.messages.associateBy { it.id } }
    ReadingPage {
        block("instructions") {
        Text("本机整理进度", style = MaterialTheme.typography.headlineSmall)
        ExpandSection("运行与通知设置") {
        Text("未完成的网络阶段可能重发并再次计费；已保存的阶段会复用。超过300秒或32768 token的长请求，以及任何超时，均等待手动重试；其他可重试错误最多3次。不支持逐token续传。", style = MaterialTheme.typography.bodySmall)
        Text("每次请求最多6000秒；Agent最多4轮及一次修订，独立复核使用其覆盖模型的预算。Android调度、前台服务配额、省电与服务端网关仍可能中断，100分钟真机运行未验证。", style = MaterialTheme.typography.bodySmall)
        Text("可见正文最多4 MiB UTF-8、单个SSE事件32 MiB、整次传输64 MiB；到限保留接收部分并标记不完整。它们不是token换算，不能保证524288个可见token。复核/后续输入另限80000字符，超限保留原文待人工核验，不重新生成。", style = MaterialTheme.typography.bodySmall)
        BackgroundSettings()
        }
        if(focus==null) Row { Switch(showFinished, { showFinished = it }); Text("显示完成与已取消任务", Modifier.padding(12.dp)) }
        }
        if (tasks.isEmpty()) block("empty") { EmptyState("当前没有待处理任务", "可以安心离开。原始资料和已保存的进度都在本机。") }
        tasks.forEach { task ->
            val receipt=s.receipts.find { it.taskId==task.id }; val item=library.index.items[task.itemId];val view=library.intakes[task.itemId]?.takeIf { receipt!=null && it.receipt?.id==receipt.id }
            card("task:${task.id}", item?.let { IntakeProjector.title(it) } ?: task.kind.label()) {
              section {
                Text(view?.summary ?: "${task.kind.label()} · ${task.status.label()}")
                if(receipt!=null) TextButton({go(Place.RECEIPT,receipt.id)}){Text(if(view?.action==IntakeAction.CHECK) view.caption else "查看这次收录")}

                if(receipt==null) task.itemId?.let { id -> TextButton({ openItem(id) }) { Text(s.items.find { it.id == id }?.title?.ifBlank { "查看原始资料" } ?: "资料已移除") } }
                ExpandSection("处理详情") {
                Text("${task.stage.label()} · 本阶段 ${task.attempts}/${task.maxAttempts} 次 · 输入 v${task.inputVersion}", style = MaterialTheme.typography.bodySmall)
                if (task.status == TaskStatus.RUNNING) { LinearProgressIndicator(Modifier.fillMaxWidth()); TaskWaiting(task) }
                if (task.error.isNotBlank()) Text(task.error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                s.knowledgeProposals.filter {it.taskId==task.id && it.needsDecision}.forEach {proposal->
                    TextButton({manage(proposal.id)}){Text("查看目录建议")}
                }
                if (receipt==null && task.status == TaskStatus.NEEDS_CONFIRMATION && task.kind != TaskKind.KNOWLEDGE) {
                    Text("请逐项核对题干、学生作答、教师批注及错因。认可一处不会确认整份结果。", style = MaterialTheme.typography.bodySmall)
                    task.itemId?.let { itemId -> Button({ openReview(itemId, task.id, null) }) { Text("和AI核对 / 告诉AI哪里不对") } }
                }
                s.dialogues.firstOrNull { it.id == task.dialogueId }?.let { d ->
                    TextButton({ openReview(d.itemId, d.sourceTaskId, d.sourceAnalysisId) }) { Text("继续已保存的逐项核对") }
                }
              }
                if (task.status == TaskStatus.COMPLETED && task.artifact.isNotBlank() && task.kind == TaskKind.VARIANT) {
                    val variant = runCatching { StructuredOutput.variant(task.artifact) }.getOrNull()
                    variant?.let { value ->
                        section { Text("AI 生成 · 待人工核验", style = MaterialTheme.typography.labelMedium); Text(value.trainingGoal) }
                        body(value.text, readerSource("variant", task.itemId, task.id, "body"))
                        gate("answer", "参考答案与模型复核", "默认折叠，复核不保证正确") {
                            body(value.answer, readerSource("variant", task.itemId, task.id, "answer"))
                            body(task.checkArtifact, readerSource("variant", task.itemId, task.id, "review"))
                        }
                        section {
                        if (TaskQueue.validInput(s, task)) TextButton({ vm.action { vm.repo.change { TaskResults.saveVariant(it, task.id) }; openItem(TaskResults.variantItemId(task.id)) } }) { Text("确认保存为待核验练习") }
                        else Text("来源已修改，旧结果仅供查看，请重新生成。", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (task.status == TaskStatus.COMPLETED && task.artifact.isNotBlank() && task.kind == TaskKind.MEMORY) {
                    val candidate = runCatching { StructuredOutput.memory(task.artifact, s) }.getOrNull()
                    if (candidate != null && TaskQueue.validInput(s, task)) {
                        body(candidate.text, readerSource("memory", task.id, "candidate"))
                        section { TextButton({ vm.action { vm.repo.change { TaskResults.acceptMemory(it, task.id) } } }) { Text("确认保存记忆候选") } }
                    } else section { Text("候选来源已失效，不能保存。") }
                }
                messages[task.responseId]?.takeIf { it.text.isNotBlank() }?.let { message ->
                    if (task.kind in setOf(TaskKind.HINT, TaskKind.ANALYZE, TaskKind.EXPLAIN, TaskKind.SEARCH, TaskKind.SUMMARY, TaskKind.CHECK)) {
                        body(message.text, message.readerSource(), streaming = task.status == TaskStatus.RUNNING)
                    } else gate("response", "核对原始响应", message.status) {
                        body(message.text, message.readerSource(), streaming = task.status == TaskStatus.RUNNING)
                    }
                }
              section {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.status in TaskQueue.runnable + setOf(TaskStatus.RUNNING, TaskStatus.WAITING_CONFIG))
                        TextButton({ vm.action { vm.scheduler.stop(task.id, true) } }) { Text("暂停") }
                    if (task.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED, TaskStatus.INTERRUPTED, TaskStatus.WAITING_CONFIG))
                        TextButton({ vm.action { vm.repo.change { TaskQueue.retry(it, task.id) } } }) { Text("重试，可能再次计费") }
                    if (task.status !in TaskQueue.terminal) TextButton({ vm.action { vm.scheduler.stop(task.id) } }) { Text("取消任务") }
                    if (task.kind !in setOf(TaskKind.ORGANIZE,TaskKind.REVIEW,TaskKind.KNOWLEDGE) && task.status in setOf(TaskStatus.CANCELLED, TaskStatus.STALE)) TextButton({ vm.action { vm.repo.change { TaskQueue.enqueue(it, task.kind, task.itemId, task.request) } } }) { Text("重新发起") }
                }
              }
            }
        }
    }
}

@Composable fun TaskWaiting(task: StudyTask) {
    var current by remember(task.id, task.startedAt) { mutableLongStateOf(now()) }
    LaunchedEffect(task.id, task.startedAt) { while (true) { delay(1000); current = now() } }
    val seconds = ((current - task.startedAt.coerceAtLeast(1)) / 1000).coerceAtLeast(0)
    Text("本阶段已等待 ${seconds / 60}分${seconds % 60}秒 · ${task.phaseDetail.ifBlank { task.stage.displayName() }}", style = MaterialTheme.typography.bodySmall)
}
