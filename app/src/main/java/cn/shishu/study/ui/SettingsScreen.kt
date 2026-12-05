package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel

fun TaskKind.label() = when(this) {
    TaskKind.KNOWLEDGE -> "知识结构整理"
    TaskKind.REVIEW -> "和AI核对"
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
            vm.repo.change { it.withProvider(provider) }
            editing = null; if (s.providers.isEmpty() && !s.preferences.autoConsent) autoConsent = true; vm.notice.value = "配置已保存，新的请求会使用这些参数"
        } }
        return
    }
    val choices = remember(s.providers, p.defaultProviderId) { s.taskModelChoices() }
    val byId = remember(choices) { choices.associateBy { it.configId } }
    var choosingTask by remember { mutableStateOf<TaskKind?>(null) }
    LazyPage {
        block("providers-heading") { SheetCard("模型提供商") {
            Text("${s.providers.size} 个配置 · ${s.providers.find { it.id == p.defaultProviderId }?.model ?: "尚未选择默认模型"}", style = MaterialTheme.typography.bodySmall)
            if (s.providers.isEmpty()) Text("尚未配置 · 离线收录、检索与备份仍可用")
        } }
        items(s.providers, key = { it.id }, contentType = { "provider" }) { provider ->
            SheetCard(byId.getValue(provider.id).detail) {
                Text(provider.model, style = MaterialTheme.typography.titleSmall)
                Text("${provider.protocol} · ${provider.effort.ifBlank { "不指定思考强度" }} · ${if (vm.ai.vault.has(provider.id)) "密钥已加密" else "未配置密钥"}", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({ vm.preferences { it.copy(defaultProviderId = provider.id) } }) { Text(if (p.defaultProviderId == provider.id) "默认提供商 ✓" else "设为默认") }
                    TextButton({ editing = provider }) { Text("编辑 / 测试") }
                    TextButton({ removing = provider }) { Text("删除") }
                }
            }
        }
        block("add-provider") { Button({ editing = RequestPolicy.newProvider() }) { Text("添加提供商") } }
        block("preferences") {
        ExpandSection("按任务覆盖", "识别 / 辅导 / 总结使用的模型") {
            if (s.providers.isEmpty()) Text("尚未配置模型，各任务暂无可用提供商。")
            else TaskKind.entries.forEach { task ->
                OutlinedButton({ choosingTask = task }, Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(task.label(), style = MaterialTheme.typography.labelLarge)
                        ModelChoiceText(byId.getValue(p.overrides[task]))
                    }
                }
            }
        }
        SheetCard("收录后的自动处理") {
            Row { Switch(p.autoAnalysis, { enabled -> if (enabled) autoConsent = true else vm.preferences { it.copy(autoAnalysis = false) } }); Text("自动整理与分析", Modifier.padding(12.dp)) }
            Text(if (p.autoAnalysis) "仅点“完成收录／保存笔记”后发送本次有效输入；返回只保留草稿，不会补传旧资料。" else "当前只存本机，原始资料始终先保存本机。", style = MaterialTheme.typography.bodySmall)
            Text("新收录的默认类别")
            Choices(ItemCollection.entries,p.importCollection,ItemCollection::label,vm::selectImportCollection)
            TextButton(tasks) { Text("整理进度与通知设置") }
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
            Row { Switch(p.autoMethodEvidence, { enabled -> vm.preferences { it.copy(autoMethodEvidence = enabled) } }, enabled = p.memoryEnabled); Text("整理时依据我的作答观察具体方法", Modifier.padding(12.dp)) }
            Text("只在已授权的整理请求中观察，不另行联网。关闭后不采集；重新开启不会补记旧题。")
            Text("关闭后不计算或发送跨题画像，当前题仍可识别和分析。", style = MaterialTheme.typography.bodySmall)
            TextButton(memory) { Text("查看、修订与排除记忆") }
        }
        OutlinedButton(data, Modifier.fillMaxWidth()) { Text("数据与备份恢复") }
        Text("拾数 · 提示词 ${Prompts.VERSION}\n模型与程序复核均不能保证数学正确。", style = MaterialTheme.typography.bodySmall)
        }
    }
    choosingTask?.let { task ->
        TaskModelPicker(task, choices, p.overrides[task], { choosingTask = null }) { configId ->
            choosingTask = null
            vm.action { vm.repo.change { it.withTaskModel(task, configId) } }
        }
    }
    if (autoConsent) AlertDialog(onDismissRequest = { autoConsent = false }, title = { Text("开启收录后自动分析？") },
        text = { Text("明确点下保存且所有图片范围确认后，题干、过程与确认的图片会发送给你配置的在线提供商，产生接口用量。资料先保存本机；相册、相机、锁屏和旋转不结束收录。纯题干不推断具体错因，低置信内容需核对。可随时关闭并取消自动任务。") },
        confirmButton = { TextButton({ vm.preferences { it.copy(autoAnalysis = true, autoConsent = true) }; autoConsent = false }) { Text("开启自动模式") } },
        dismissButton = { TextButton({ autoConsent = false }) { Text("保持手动") } })
    removing?.let { provider -> Confirm("删除提供商？", "删除此配置和其加密密钥，学习资料会保留。任务覆盖将回到默认配置。", { removing = null }) {
        vm.action {
            vm.repo.change { it.withoutProvider(provider.id) }
            vm.ai.vault.remove(provider.id); removing = null
        }
    } }
}

@Composable private fun ModelChoiceText(choice: TaskModelChoice) {
    Text(choice.title, style = MaterialTheme.typography.bodyLarge)
    if (choice.detail.isNotEmpty()) Text(choice.detail, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun TaskModelPicker(task: TaskKind, choices: List<TaskModelChoice>, selectedId: String?,
    dismiss: () -> Unit, choose: (String?) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("${task.label()} · 选择模型") }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).selectableGroup()) {
            items(choices, key = { it.configId ?: "follow-default" }) { choice ->
                val selected = choice.configId == selectedId
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { choose(choice.configId) }
                    .padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected, onClick = null)
                    Column(Modifier.weight(1f)) { ModelChoiceText(choice) }
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("取消") } })
}

@Composable private fun ProviderEditor(vm: StudyViewModel, original: Provider, back: () -> Unit, save: (Provider, String) -> Unit) {
    var p by remember(original.id) { mutableStateOf(original) }
    var key by remember { mutableStateOf("") }
    var catalog by remember { mutableStateOf<ModelCatalog?>(null) }
    var picker by remember { mutableStateOf(false) }
    var removeKey by remember { mutableStateOf(false) }
    var tokens by remember { mutableStateOf(p.outputTokens.toString()) }
    var timeout by remember { mutableStateOf(p.timeoutSeconds.toString()) }
    var fetching by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var listMessage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val listGuard = remember { RequestGuard() }; val testGuard = remember { RequestGuard() }
    var listJob by remember { mutableStateOf<Job?>(null) }; var testJob by remember { mutableStateOf<Job?>(null) }
    fun invalidateTest() { testGuard.invalidate(); testJob?.cancel(); testing = false }
    fun invalidateEndpoint() {
        listGuard.invalidate(); listJob?.cancel(); fetching = false; catalog = null; listMessage = ""; picker = false
        invalidateTest()
    }
    fun edit(next: Provider) {
        if (next.baseUrl != p.baseUrl || next.protocol != p.protocol) invalidateEndpoint()
        if (CapabilityConfig.of(next) != CapabilityConfig.of(p)) invalidateTest()
        p = if (CapabilityConfig.of(next) != CapabilityConfig.of(p)) next.copy(capabilityEvidence = null) else next
    }
    fun fetch() {
        picker = true; fetching = true; listMessage = ""
        val ticket = listGuard.begin(); listJob?.cancel()
        val candidate = p; val draftKey = key
        listJob = scope.launch {
            try {
                val result = vm.ai.models(candidate, draftKey)
                if (listGuard.accepts(ticket)) { catalog = result; listMessage = if (result.ids.isEmpty()) "接口未返回可选模型，可手工输入 ID。" else "" }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (listGuard.accepts(ticket)) listMessage = if (e is ProviderFailure || e is IllegalArgumentException) e.message.orEmpty().take(240) else "获取失败，可手工输入模型 ID。" }
            finally { if (listGuard.accepts(ticket)) fetching = false }
        }
    }
    fun test(kind: String) {
        invalidateTest(); testing = true
        val ticket = testGuard.begin(); val candidate = p; val draftKey = key
        testJob = scope.launch {
            try {
                val result = vm.ai.test(candidate, draftKey, kind)
                if (testGuard.accepts(ticket) && result.matches(p)) p = p.copy(capabilityEvidence = result)
            } finally { if (testGuard.accepts(ticket)) testing = false }
        }
    }
    Page {
        Text("提供商配置", style = MaterialTheme.typography.headlineSmall)
        Field(p.name, "名称", { edit(p.copy(name = it)) }); Field(p.baseUrl, "HTTPS Base URL", { edit(p.copy(baseUrl = it)) })
        CompactChoice("协议", listOf("Responses", "Chat Completions"), if (p.protocol == Protocol.RESPONSES) "Responses" else "Chat Completions") {
            edit(p.copy(protocol = if (it == "Responses") Protocol.RESPONSES else Protocol.CHAT))
        }
        OutlinedTextField(key, { invalidateEndpoint(); key = it; p = p.copy(capabilityEvidence = null) }, Modifier.fillMaxWidth(), label = { Text(if (vm.ai.vault.has(p.id)) "新 API Key（留空保留）" else "API Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Text("使用 Android Keystore 加密；不进入普通备份。", style = MaterialTheme.typography.bodySmall)
        if (vm.ai.vault.has(p.id)) TextButton({ removeKey = true }) { Text("移除已保存的密钥") }
        Field(p.model, "模型 ID（可手工输入自定义 ID）", { edit(p.copy(model = it)) })
        OutlinedButton({ if (catalog == null) fetch() else picker = true }) { Text(if (catalog == null) "获取 / 选择模型" else "搜索 / 选择模型（${catalog!!.ids.size}）") }
        Text("模型 ID 按接口原样保留。列表成功不代表思考、图片或工具能力已确认。", style = MaterialTheme.typography.bodySmall)
        CompactChoice("思考强度", RequestPolicy.efforts.map { it.ifEmpty { "不指定" } }, p.effort.ifEmpty { "不指定" }) { edit(p.copy(effort = if (it == "不指定") "" else it)) }
        Text("所选值原样发送；不指定则不发送。未验证的档位也可尝试，不会自动降为 high / xhigh。", style = MaterialTheme.typography.bodySmall)
        Field(tokens, "输出 token 上限（128–524288）", { tokens = it; edit(p.copy(outputTokens = it.toIntOrNull() ?: 0)) })
        Field(timeout, "单次请求超时秒数（10–6000）", { timeout = it; edit(p.copy(timeoutSeconds = it.toIntOrNull() ?: 0)) })
        OutlinedButton({ tokens = RequestPolicy.MAX_TOKENS.toString(); timeout = RequestPolicy.MAX_TIMEOUT_SECONDS.toString()
            edit(p.copy(outputTokens = RequestPolicy.MAX_TOKENS, timeoutSeconds = RequestPolicy.MAX_TIMEOUT_SECONDS)) }) { Text("长思考设置：524288 token / 6000秒") }
        Text("回填后请保存。token 是最大生成预算，部分接口计入隐藏推理；它不是上下文窗口或思考强度。模型 / 中转可能拒绝或自行限制 524288；高额度可能增加延时和费用。", style = MaterialTheme.typography.bodySmall)
        Text("超时限制每一次模型请求（含首字节等待及接收）。多轮 Agent / 修订 / 独立复核可能累计更久；连接20秒、写入30秒独立限制。服务端网关和 Android 限制仍可能中断。", style = MaterialTheme.typography.bodySmall)
        Text("可见输出安全限额与 token 无直接换算关系，详细限额见后台任务说明。", style = MaterialTheme.typography.bodySmall)
        Row { Switch(p.stream, { edit(p.copy(stream = it)) }); Text("流式输出", Modifier.padding(12.dp)) }
        ExpandSection("图片与工具", "用户声明；不代表测试通过") {
            Row { Checkbox(p.vision, { edit(p.copy(vision = it)) }); Text("允许图片输入", Modifier.padding(top = 12.dp)) }
            Row { Checkbox(p.tools, { edit(p.copy(tools = it)) }); Text("允许工具调用", Modifier.padding(top = 12.dp)) }
        }
        SheetCard("按需接口测试") {
            Text("使用当前编辑的端点、模型、档位与密钥（留空使用已有密钥）；仅点击后请求，128 token / 30秒。测试不验证524288预算，也不证明隐藏推理执行情况。", style = MaterialTheme.typography.bodySmall)
            CompactChoice("发起测试", listOf("连接", "思考强度", "图片", "工具"), "选择测试项目") { test(it) }
            if (testing) { LinearProgressIndicator(Modifier.fillMaxWidth()); TextButton({ invalidateTest(); p = p.copy(capabilityEvidence = null) }) { Text("取消测试") } }
            val evidence = p.capabilityEvidence?.takeIf { it.matches(p) }
            Text(if (evidence == null) "未验证" else "${evidence.kind} · ${when(evidence.status) { CapabilityStatus.ACCEPTED -> "本次接口测试接受"; CapabilityStatus.REJECTED -> "参数被拒绝（具体参数未确认）"; CapabilityStatus.UNCONFIRMED -> "网络或其他失败，未确认" }}\n${evidence.detail}")
        }
        Button({ save(p, key) }, Modifier.fillMaxWidth()) { Text("保存配置") }
        TextButton(back) { Text("取消编辑 / 返回") }
    }
    if (picker) ModelPicker(catalog, p.model, fetching, listMessage, { picker = false }, ::fetch) { edit(p.copy(model = it)); picker = false }
    if (removeKey) Confirm("移除密钥？", "此提供商需重新填写密钥才能联网。", { removeKey = false }) {
        vm.action { vm.ai.vault.remove(p.id); invalidateEndpoint(); p = p.copy(capabilityEvidence = null); removeKey = false; vm.notice.value = "密钥已移除" }
    }
}

@Composable private fun CompactChoice(label: String, options: List<String>, selected: String, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text("$label：$selected") }
        DropdownMenu(expanded, { expanded = false }, Modifier.heightIn(max = 360.dp)) {
            options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; choose(option) }) }
        }
    }
}

@Composable private fun ModelPicker(catalog: ModelCatalog?, selected: String, loading: Boolean, message: String,
    dismiss: () -> Unit, refresh: () -> Unit, choose: (String) -> Unit) {
    var query by remember { mutableStateOf("") }; var detail by remember { mutableStateOf<String?>(null) }
    val matches = backgroundValue(emptyList<String>(), catalog, query) { catalog?.search(query).orEmpty() }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(16.dp).imePadding().heightIn(max = 620.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Text("选择模型", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("搜索模型 ID（忽略大小写）") }, singleLine = true)
                Text("${matches.size} 个结果 / ${catalog?.ids?.size ?: 0} 个候选", style = MaterialTheme.typography.bodySmall)
                if (catalog != null && catalog.omitted > 0) Text("已省略 ${catalog.omitted} 个无效 / 超限候选；最多保留10000个，可手工输入完整ID。", color = MaterialTheme.colorScheme.error)
                if (loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("正在获取；可取消或返回手工输入。") }
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 400.dp)) {
                    if (matches.isEmpty() && !loading) item { Text("没有匹配模型，可返回手工输入自定义 ID。", Modifier.padding(vertical = 16.dp)) }
                    items(matches, key = { it }, contentType = { "model" }) { id ->
                        Row(Modifier.fillMaxWidth().clickable { choose(id) }.padding(vertical = 8.dp)) {
                            RadioButton(selected == id, { choose(id) })
                            Text(id, Modifier.weight(1f).padding(top = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton({ detail = id }) { Text("详情") }
                        }
                    }
                }
                Row { TextButton(refresh, enabled = !loading) { Text("重新获取") }; TextButton(dismiss) { Text("取消 / 手工输入") } }
            }
        }
    }
    detail?.let { id -> AlertDialog(onDismissRequest = { detail = null }, title = { Text("完整模型 ID") },
        text = { SelectionContainer { Text(id, Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton({ choose(id); detail = null }) { Text("选择此模型") } }, dismissButton = { TextButton({ detail = null }) { Text("返回") } }) }
}
