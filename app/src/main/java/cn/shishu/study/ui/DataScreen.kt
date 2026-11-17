package cn.shishu.study.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun DataScreen(vm: StudyViewModel, s: Snapshot, restored: () -> Unit) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<StagedBackup?>(null) }
    var working by remember { mutableStateOf(false) }; var cleanup by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.action {
        working = true
        try { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt").use { out -> vm.repo.export(requireNotNull(out) { "无法创建备份文件" }) } }; vm.notice.value = "数据和媒体备份已导出，密钥不包含在内" }
        finally { working = false }
    } }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.action {
        working = true
        try { pending?.close(); pending = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri).use { input -> Backup.inspect(requireNotNull(input) { "无法读取备份" }, context.cacheDir) } } }
        finally { working = false }
    } }
    DisposableEffect(Unit) { onDispose { pending?.close() } }
    Page {
        Text("资料在你手里", style = MaterialTheme.typography.headlineSmall)
        SheetCard("本机数据") {
            Text("${s.items.count { !it.archived }} 条资料 · ${s.media.size} 份图片文件（含派生图） · ${s.events.size} 次学习事件")
            Text("图片记录约 ${s.media.sumOf { it.size } / (1024 * 1024)} MB。卸载应用会删除本机资料。")
            Text("备份包括资料、原图、有效裁剪图、草稿、分段来源、讨论、事件、记忆、任务和无密钥的设置。不含 API Key、临时图片或日志。", style = MaterialTheme.typography.bodySmall)
        }
        Button({ export.launch("拾数备份-${java.time.LocalDate.now()}.zip") }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("导出完整备份") }
        OutlinedButton({ restore.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("选择备份并检查") }
        Text("支持 schema 1 / 2 / 3、总大小不超过 256 MB。先检查全部附件与引用，再确认覆盖；失败保留现有资料。")
        TextButton({ cleanup = true }, enabled = !working) { Text("清理已不被资料引用的图片文件") }
        if (working) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("正在处理本地文件…") }
    }
    pending?.let { staged -> Confirm("备份检查通过，覆盖恢复？", "将以备份中的 ${staged.snapshot.items.size} 条资料和 ${staged.snapshot.media.size} 张图片替换当前题库、讨论、事件与设置。请先导出现有资料。所有提供商都需重新配置密钥。", {
        staged.close(); pending = null
    }) { vm.action {
        require(vm.state.value.tasks.none { it.status == TaskStatus.RUNNING }) { "请先取消当前 AI 请求，再恢复备份" }
        working = true
        try { vm.repo.restore(staged); runCatching { vm.ai.vault.clear() }; staged.close(); pending = null; vm.notice.value = "恢复完成，请重新填写提供商密钥"; restored() }
        finally { working = false }
    } } }
    if (cleanup) Confirm("清理无引用图片？", "只删除没有资料、草稿或历史分析引用的文件。有效裁剪图、仍引用的原图和拆并来源会保留。", { cleanup = false }) { vm.action { val bytes = vm.repo.clearUnusedMedia(); cleanup = false; vm.notice.value = "已清理 ${bytes / 1024} KB 无引用文件" } }
}
