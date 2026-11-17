package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

fun TaskKind.label() = when(this) {
    TaskKind.ORGANIZE -> "图片整理"; TaskKind.HINT -> "一点提示"; TaskKind.EXPLAIN -> "完整讲解"; TaskKind.ANALYZE -> "分析我的过程"
    TaskKind.SEARCH -> "查找题目"; TaskKind.SUMMARY -> "学习总结"; TaskKind.VARIANT -> "生成变式"; TaskKind.CHECK -> "独立复核"; TaskKind.MEMORY -> "记忆候选"
}

@Composable fun SettingsScreen(vm: StudyViewModel, s: Snapshot, memory: () -> Unit, data: () -> Unit, tasks: () -> Unit) {
    var editing by remember { mutableStateOf<Provider?>(null) }; var removing by remember { mutableStateOf<Provider?>(null) }
    var autoConsent by remember { mutableStateOf(false) }
    val p = s.preferences
    if (editing != null) {
        ProviderEditor(vm, editing!!, { editing = null }) { provider, key -> vm.action {
            ProtocolAdapter.base(provider); ProtocolAdapter.validate(provider)
            if (key.isNotBlank()) vm.ai.vault.put(provider.id, key)
            vm.repo.change { it.copy(providers = it.providers.filterNot { old -> old.id == provider.id } + provider,
                preferences = if (it.preferences.defaultProviderId == null) it.preferences.copy(defaultProviderId = provider.id) else it.preferences) }
            editing = null; if (s.providers.isEmpty() && !s.preferences.autoConsent) autoConsent = true; vm.notice.value = "配置已保存，新的请求会使用这些参数"
        } }
        return
    }
    Page {
        SheetCard("模型提供商") {
            Text("${s.providers.size} 个配置 · ${s.providers.find { it.id == p.defaultProviderId }?.model ?: "尚未选择默认模型"}", style = MaterialTheme.typography.bodySmall)
            if (s.providers.isEmpty()) Text("尚未配置 · 离线收录、检索与备份仍可用")
            s.providers.forEach { provider ->
                Text("${provider.name} · ${provider.model}", style = MaterialTheme.typography.titleSmall)
                Text("${provider.protocol} · ${provider.effort.ifBlank { "不指定思考强度" }} · ${if (vm.ai.vault.has(provider.id)) "密钥已加密" else "未配置密钥"}", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({ vm.preferences { it.copy(defaultProviderId = provider.id) } }) { Text(if (p.defaultProviderId == provider.id) "默认提供商 ✓" else "设为默认") }
                    TextButton({ editing = provider }) { Text("编辑 / 测试") }
                    TextButton({ removing = provider }) { Text("删除") }
                }
            }
            Button({ editing = Provider() }) { Text("添加提供商") }
        }
        if (s.providers.isNotEmpty()) ExpandSection("按任务覆盖", "识别 / 辅导 / 总结使用的模型") {
            TaskKind.entries.forEach { task ->
                Text(task.label())
                Choices(listOf("跟随默认") + s.providers.map { "${it.name} · ${it.id.take(4)}" },
                    s.providers.find { it.id == p.overrides[task] }?.let { "${it.name} · ${it.id.take(4)}" } ?: "跟随默认") { choice ->
                    val id = s.providers.find { "${it.name} · ${it.id.take(4)}" == choice }?.id
                    vm.preferences { it.copy(overrides = if (id == null) it.overrides - task else it.overrides + (task to id)) }
                }
            }
        }
        SheetCard("收录后的自动处理") {
            Row { Switch(p.autoAnalysis, { enabled -> if (enabled) autoConsent = true else vm.preferences { it.copy(autoAnalysis = false) } }); Text("自动整理与分析", Modifier.padding(12.dp)) }
            Text(if (p.autoAnalysis) "新收录、补充过程和题干校正后自动排队。只发送当前任务必要资料。" else "当前手动模式，原始资料始终先保存本机。", style = MaterialTheme.typography.bodySmall)
            TextButton(tasks) { Text("后台任务与通知设置") }
        }
        ExpandSection("阅读与动效", "主题 / 字号 / 减少动态效果") {
            Choices(listOf("跟随系统", "浅色", "深色"), when(p.theme) { "light" -> "浅色"; "dark" -> "深色"; else -> "跟随系统" }) { value -> vm.preferences { it.copy(theme = when(value) { "浅色" -> "light"; "深色" -> "dark"; else -> "system" }) } }
            Text("字号 ${(p.fontScale * 100).toInt()}%（叠加系统字号）")
            var scale by remember(p.fontScale) { mutableFloatStateOf(p.fontScale) }
            Slider(scale, { scale = it }, valueRange = 0.9f..1.4f, steps = 4, onValueChangeFinished = { vm.preferences { it.copy(fontScale = scale) } })
            Choices(listOf("跟随系统", "标准", "减少"), when(p.motion) { "standard" -> "标准"; "reduce" -> "减少"; else -> "跟随系统" }) { value -> vm.preferences { it.copy(motion = when(value) { "减少" -> "reduce"; "标准" -> "standard"; else -> "system" }) } }
            Text("系统关闭动画时始终减少动效。", style = MaterialTheme.typography.bodySmall)
        }
        ExpandSection("学习偏好与记忆", if (p.memoryEnabled) "个性化记忆已开启" else "已关闭跨题画像") {
            var style by remember(p.tutoringStyle) { mutableStateOf(p.tutoringStyle) }
            Field(style, "讲解风格（不改变高中数学规范）", { style = it.take(500) }, 2)
            TextButton({ vm.preferences { it.copy(tutoringStyle = style) } }) { Text("保存偏好") }
            Row { Switch(p.memoryEnabled, { enabled -> vm.preferences { it.copy(memoryEnabled = enabled, contextEpoch = now()) } }); Text("个性化学习记忆", Modifier.padding(12.dp)) }
            Text("关闭后不计算或发送跨题画像，当前题仍可识别和分析。", style = MaterialTheme.typography.bodySmall)
            TextButton(memory) { Text("查看、修订与排除记忆") }
        }
        OutlinedButton(data, Modifier.fillMaxWidth()) { Text("数据与备份恢复") }
        Text("拾数 0.2.0 · 提示词 ${Prompts.VERSION}\n模型与程序复核均不能保证数学正确。", style = MaterialTheme.typography.bodySmall)
    }
    if (autoConsent) AlertDialog(onDismissRequest = { autoConsent = false }, title = { Text("开启收录后自动分析？") },
        text = { Text("新保存的题图、题干及过程会发送给你配置的在线提供商，产生接口用量。资料先保存本机；纯题干不推断具体错因，低置信内容需核对。可随时关闭并取消自动任务。") },
        confirmButton = { TextButton({ vm.preferences { it.copy(autoAnalysis = true, autoConsent = true) }; autoConsent = false }) { Text("开启自动模式") } },
        dismissButton = { TextButton({ autoConsent = false }) { Text("保持手动") } })
    removing?.let { provider -> Confirm("删除提供商？", "删除此配置和其加密密钥，学习资料会保留。任务覆盖将回到默认配置。", { removing = null }) {
        vm.action {
            vm.repo.change { it.copy(providers = it.providers.filterNot { old -> old.id == provider.id }, preferences = it.preferences.copy(
                defaultProviderId = if (it.preferences.defaultProviderId == provider.id) it.providers.firstOrNull { other -> other.id != provider.id }?.id else it.preferences.defaultProviderId,
                overrides = it.preferences.overrides.filterValues { id -> id != provider.id })) }
            vm.ai.vault.remove(provider.id); removing = null
        }
    } }
}

@Composable private fun ProviderEditor(vm: StudyViewModel, original: Provider, back: () -> Unit, save: (Provider, String) -> Unit) {
    var p by remember(original.id) { mutableStateOf(original) }; var key by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<String>()) }; var removeKey by remember { mutableStateOf(false) }
    var tokens by remember { mutableStateOf(p.outputTokens.toString()) }; var timeout by remember { mutableStateOf(p.timeoutSeconds.toString()) }
    var efforts by remember { mutableStateOf(p.supportedEfforts.joinToString(",")) }
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    Page {
        Text("提供商配置", style = MaterialTheme.typography.headlineSmall)
        Field(p.name, "名称", { p = p.copy(name = it) }); Field(p.baseUrl, "HTTPS Base URL", { p = p.copy(baseUrl = it) })
        Choices(listOf("Responses", "Chat Completions"), if (p.protocol == Protocol.RESPONSES) "Responses" else "Chat Completions") { p = p.copy(protocol = if (it == "Responses") Protocol.RESPONSES else Protocol.CHAT) }
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(if (vm.ai.vault.has(p.id)) "新 API Key（留空保留）" else "API Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Text("使用 Android Keystore 加密；不进入普通备份。", style = MaterialTheme.typography.bodySmall)
        if (vm.ai.vault.has(p.id)) TextButton({ removeKey = true }) { Text("移除已保存的密钥") }
        Field(p.model, "模型 ID（可手工输入）", { p = p.copy(model = it) })
        OutlinedButton({ vm.ai.models(p, key) { models = it } }, enabled = !ai.running) { Text("获取模型列表") }
        if (models.isNotEmpty()) Choices(models.take(80), p.model) { p = p.copy(model = it) }
        SheetCard("明确的兼容能力声明") {
            Text("以下声明由你依据提供商填写，未测试不代表支持。max 会原样发送，不会自动降档。")
            Row { Checkbox(p.vision, { p = p.copy(vision = it) }); Text("支持图片输入", Modifier.padding(top = 12.dp)) }
            Row { Checkbox(p.tools, { p = p.copy(tools = it) }); Text("支持工具调用", Modifier.padding(top = 12.dp)) }
            Field(efforts, "支持的思考档位（逗号分隔，如 low,high,max）", { efforts = it; p = p.copy(supportedEfforts = tags(it)) })
            Choices(listOf("不指定", "none", "minimal", "low", "medium", "high", "xhigh", "max"), p.effort.ifBlank { "不指定" }) { p = p.copy(effort = if (it == "不指定") "" else it) }
        }
        Field(tokens, "输出 token 上限（128–32768）", { tokens = it; p = p.copy(outputTokens = it.toIntOrNull() ?: 0) })
        Field(timeout, "超时秒数（10–300）", { timeout = it; p = p.copy(timeoutSeconds = it.toIntOrNull() ?: 0) })
        Row { Switch(p.stream, { p = p.copy(stream = it) }); Text("流式输出", Modifier.padding(12.dp)) }
        Button({ save(p, key) }, Modifier.fillMaxWidth()) { Text("保存配置") }
        Text("能力测试使用已保存密钥；修改配置后先保存，再打开测试。")
        Choices(listOf("连接", "图片", "工具", "思考强度"), "") { if (!ai.running) vm.ai.test(p, it) }
        if (ai.running) { LinearProgressIndicator(Modifier.fillMaxWidth()); TextButton(vm.ai::cancel) { Text("取消请求") } }
        if (ai.status.isNotBlank()) Text(ai.status)
        if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
        Text(vm.state.value.providers.find { it.id == p.id }?.capabilityReport ?: p.capabilityReport, style = MaterialTheme.typography.bodySmall)
        TextButton(back) { Text("返回设置") }
    }
    if (removeKey) Confirm("移除密钥？", "此提供商需重新填写密钥才能联网。", { removeKey = false }) { vm.action { vm.ai.vault.remove(p.id); removeKey = false; vm.notice.value = "密钥已移除" } }
}
