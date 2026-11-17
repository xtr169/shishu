package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import kotlinx.serialization.decodeFromString

fun EvidenceKind.label() = when(this) { EvidenceKind.ATTEMPT -> "一次尝试"; EvidenceKind.STUCK -> "仍有卡点"; EvidenceKind.SELF_UNDERSTOOD -> "自述看懂"; EvidenceKind.INDEPENDENT_CORRECT -> "独立做对"; EvidenceKind.CORRECTION -> "错误修正" }

@Composable fun VariantPanel(vm: StudyViewModel, item: Item, open: (String) -> Unit) {
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    var answer by remember { mutableStateOf(false) }
    SheetCard("同一思路，换个角度") {
        Text("生成的练习需人工核验，不会自动进入可靠复习题池。")
        OutlinedButton({ vm.ai.variant(item.id) }, enabled = !ai.running) { Text("生成一道变式并独立复核") }
        if (ai.itemId == item.id && ai.task == TaskKind.VARIANT) {
            Text(ai.status); if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
            if (ai.running) TextButton(vm.ai::cancel) { Text("取消") }
            ai.variant?.let { variant ->
                Text("AI 生成 · 待核验", color = MaterialTheme.colorScheme.tertiary)
                Text("目标：${variant.trainingGoal}"); MathText(variant.text)
                TextButton({ answer = !answer }) { Text(if (answer) "收起答案" else "查看参考答案与复核") }
                if (answer) { MathText(variant.answer); if (ai.review.isNotBlank()) MathText("模型复核（非保证）：\n${ai.review}") }
                Button({ vm.action {
                    val generated = Item(title = variant.title, text = variant.text, answer = variant.answer, generated = true, needsCheck = true,
                        trainingGoal = variant.trainingGoal, verification = if (ai.review.isBlank()) "未核验" else "模型复核过，待人工核验",
                        checkReport = ai.review, sourceIds = listOf(item.id), knowledge = item.knowledge, methods = item.methods, source = "补充")
                    vm.repo.change { it.saveItem(generated) }; vm.ai.state.value = ai.copy(variant = null); open(generated.id)
                } }, enabled = !ai.running) { Text("确认保存为待核验练习") }
            }
        }
    }
}

@Composable fun ColumnScope.TutoringPanel(vm: StudyViewModel, s: Snapshot, item: Item, chat: () -> Unit) {
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    var proposal by remember { mutableStateOf<ImportJob?>(null) }
    var detail by rememberSaveable(item.id) { mutableStateOf("") }
    var result by rememberSaveable(item.id) { mutableStateOf<EvidenceKind?>(null) }
    SheetCard("整理与辅导") {
        Text("原图已保存在本机。AI 整理不会自动给答案。", style = MaterialTheme.typography.bodySmall)
        val jobs = s.jobs.filter { it.itemId == item.id }.sortedByDescending { it.updatedAt }
        if (jobs.isEmpty()) OutlinedButton({ vm.action { vm.repo.change { it.copy(jobs = it.jobs + ImportJob(itemId = item.id)) } } }) { Text("创建整理任务") }
        jobs.forEach { job ->
            Text(when(job.state) { JobState.QUEUED -> "待整理"; JobState.RUNNING -> "正在整理"; JobState.SUCCEEDED -> if (job.proposal.isNotBlank()) "已整理，待确认" else "已应用"; JobState.FAILED -> "失败，可重试"; JobState.CANCELLED -> "已取消，可重试" })
            if (job.error.isNotBlank()) Text(job.error, style = MaterialTheme.typography.bodySmall)
            if (job.proposal.isNotBlank()) TextButton({ proposal = job }) { Text("预览整理结果") }
            if (job.state != JobState.RUNNING) TextButton({ vm.ai.organize(job.id) }, enabled = !ai.running) { Text(if (job.attempts == 0) "联网整理" else "重试整理") }
        }
        Button(chat, Modifier.fillMaxWidth()) { Text("进入题目辅导 · 默认只给提示") }
        if (ai.running && ai.itemId == item.id) { Text(ai.status); LinearProgressIndicator(Modifier.fillMaxWidth()); TextButton(vm.ai::cancel) { Text("取消当前请求") } }
        if (ai.error.isNotBlank() && ai.itemId == item.id) Text(ai.error, color = MaterialTheme.colorScheme.error)
        if (s.messages.any { it.itemId == item.id }) TextButton(chat) { Text("查看此题的 ${s.messages.count { it.itemId == item.id }} 条讨论") }
    }
    SheetCard("记录这次学习") {
        Text("记录事实，不用“看过”代替掌握。不会因为收题自动产生卡点。")
        Field(detail, "本次尝试、卡点或修正依据", { detail = it.take(6000) }, 2)
        Choices(EvidenceKind.entries.map { it.label() }, result?.label().orEmpty()) { label -> result = EvidenceKind.entries.first { it.label() == label } }
        Button({ result?.let { kind -> vm.action {
            vm.repo.change { Learning.append(it, LearningEvent(itemId = item.id, kind = kind, detail = detail.ifBlank { "用户记录：${kind.label()}" })) }
            detail = ""; result = null; vm.notice.value = "已记录本次表现，可在学习记忆中修订或排除"
        } } }, enabled = result != null) { Text("保存学习记录") }
        OutlinedButton({ vm.ai.memory(item.id) }, enabled = !ai.running && s.preferences.memoryEnabled) { Text("根据本题事件提出 AI 记忆候选") }
        if (ai.itemId == item.id && ai.task == TaskKind.MEMORY) {
            Text(ai.status); if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
            ai.memory?.let { candidate ->
                Text(candidate.text)
                candidate.eventIds.forEach { id -> s.events.find { it.id == id }?.let { Text("依据：${it.kind.label()} · ${it.detail.take(150)}") } }
                TextButton({ vm.action {
                    vm.repo.change { current -> Learning.validateCandidate(current, candidate)
                        current.copy(memories = current.memories + candidate.copy(userEdited = true), preferences = current.preferences.copy(contextEpoch = now())) }
                    vm.ai.state.value = ai.copy(memory = null, status = "已确认记忆候选")
                } }) { Text("确认保存此判断") }
                TextButton({ vm.ai.state.value = ai.copy(memory = null, status = "候选已丢弃") }) { Text("丢弃候选") }
            }
        }
    }
    proposal?.let { job ->
        val parsed = remember(job.proposal) { runCatching { StructuredOutput.organization(job.proposal) }.getOrNull() }
        AlertDialog(onDismissRequest = { proposal = null }, title = { Text("确认整理结果") }, text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState())) {
                Text("应用后仍标记待核验。若识别为多题，会归档原条目并保留其原图和原文。")
                parsed?.items?.forEach { Text("${it.title}\n${it.text.take(180)}\n待核验：${it.uncertainty}") }
            }
        }, confirmButton = { TextButton({ vm.action { vm.repo.change { StructuredOutput.apply(it, job.id, requireNotNull(parsed)) }; proposal = null } }, enabled = parsed != null) { Text("确认应用，再校正") } }, dismissButton = { TextButton({ proposal = null }) { Text("保留原文") } })
    }
}

@Composable fun ChatScreen(vm: StudyViewModel, s: Snapshot, itemId: String?, open: (String) -> Unit) {
    var mode by rememberSaveable(itemId) { mutableStateOf(if (itemId == null) TaskKind.SEARCH else TaskKind.HINT) }
    var question by rememberSaveable(itemId) { mutableStateOf("") }
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    val messages = s.messages.filter { it.itemId == itemId && it.task != TaskKind.SUMMARY && it.status != "进行中" }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Choices(if (itemId == null) listOf(TaskKind.SEARCH, TaskKind.HINT).map { it.label() } else listOf(TaskKind.HINT, TaskKind.ANALYZE, TaskKind.EXPLAIN).map { it.label() }, mode.label()) {
            label -> mode = TaskKind.entries.first { it.label() == label }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (messages.isEmpty()) item { EmptyState(if (itemId == null) "全局助手" else "从一个小提示开始", if (itemId == null) "例如：找出与导数有关的题目。检索使用受控本地工具。" else "选择你需要的帮助程度。完整讲解会直接给出；原图不清时请先校正题干。") }
            items(messages, key = { it.id }) { message ->
                SheetCard(if (message.role == "user") "我的请求" else "拾数 · ${message.task.label()}") {
                    if (message.status != "完成") Text(message.status, color = MaterialTheme.colorScheme.error)
                    MathText(message.text)
                    if (message.role == "user") TextButton({ vm.ai.chat(message.task, itemId, message.text) }, enabled = !ai.running) { Text("再次发送此请求") }
                    message.citations.forEach { id -> TextButton({ open(id) }) { Text("查看依据：${s.item(id).title}") } }
                }
            }
            if (ai.itemId == itemId && ai.partial.isNotBlank()) item { SheetCard("正在生成 · 未复核") { MathText(ai.partial, streaming = true) } }
        }
        if (ai.itemId == itemId) {
            if (ai.status.isNotBlank()) Text(ai.status, style = MaterialTheme.typography.bodySmall)
            if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
        }
        if (ai.running) Row { CircularProgressIndicator(Modifier.size(24.dp)); TextButton(vm.ai::cancel) { Text("取消请求") } }
        OutlinedTextField(question, { question = it.take(6000) }, Modifier.fillMaxWidth(), label = { Text("本次请求") }, maxLines = 4)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                val request = question.ifBlank { when(mode) { TaskKind.HINT -> "只给一点提示"; TaskKind.EXPLAIN -> "请完整讲解"; TaskKind.ANALYZE -> "请分析我填写的作答过程"; else -> "" } }
                val actualMode = if (mode == TaskKind.HINT && Regex("(请|我要|想看|给我).{0,3}完整(解析|讲解|解答)|^完整(解析|讲解|解答)").containsMatchIn(request)) TaskKind.EXPLAIN else mode
                vm.ai.chat(actualMode, itemId, request); question = ""
            }, enabled = !ai.running) { Text("发送") }
            if (ai.error.isNotBlank() && ai.itemId == itemId && ai.task in listOf(TaskKind.HINT, TaskKind.EXPLAIN, TaskKind.ANALYZE, TaskKind.SEARCH)) TextButton({ vm.ai.chat(ai.task, itemId, ai.request) }, enabled = !ai.running) { Text("重试上次请求") }
        }
    }
}

@Composable fun MemoryScreen(vm: StudyViewModel, s: Snapshot, open: (String) -> Unit) {
    var removing by remember { mutableStateOf<Memory?>(null) }; var excluding by remember { mutableStateOf<LearningEvent?>(null) }
    var editing by remember { mutableStateOf<Memory?>(null) }; var editedText by remember { mutableStateOf("") }
    Page {
        Text("学习记忆", style = MaterialTheme.typography.headlineSmall)
        Text(if (s.preferences.memoryEnabled) "仅根据可追溯学习事件形成判断，随新表现修订。" else "个性化记忆已关闭，后续请求不读取画像；题库与原始记录保留。")
        if (s.memories.isEmpty()) EmptyState("暂时没有学习判断", "收录资料不会生成薄弱点。记录一次实际尝试后，才会产生带证据的判断。")
        s.memories.forEach { memory -> SheetCard(if (memory.userEdited) "用户已确认或修订 · 优先保留" else "可修订学习判断") {
            Text(memory.text); Text(dateLabel(memory.updatedAt), style = MaterialTheme.typography.bodySmall)
            TextButton({ open(memory.itemId) }) { Text("来源题目：${s.item(memory.itemId).title}") }
            memory.eventIds.forEach { id -> s.events.find { it.id == id }?.let { event -> Text("证据 ${id.take(8)} · ${event.kind.label()}：${event.detail}", style = MaterialTheme.typography.bodySmall) } }
            Row { TextButton({ editing = memory; editedText = memory.text }) { Text("修订") }; TextButton({ removing = memory }) { Text("删除判断") } }
        } }
        Text("原始学习事件", style = MaterialTheme.typography.titleLarge)
        s.events.sortedByDescending { it.time }.forEach { event -> SheetCard("${event.kind.label()} · ${dateLabel(event.time)}") {
            Text(event.detail); TextButton({ open(event.itemId) }) { Text("查看题目") }
            if (event.excluded || event.id in s.preferences.suppressedEventIds) Text("已排除，不用于后续个性化与总结")
            else TextButton({ excluding = event }) { Text("排除此来源") }
        } }
    }
    removing?.let { m -> Confirm("删除学习判断？", "该判断及共用这些来源的判断会失效，旧事件停止用于个性化与总结；原始题目和记录保留。", { removing = null }) { vm.action { vm.repo.change { Learning.removeMemory(it, m.id) }; removing = null } } }
    excluding?.let { e -> Confirm("排除此学习来源？", "相关判断将失效，后续检索与总结不再使用该事件。", { excluding = null }) { vm.action { vm.repo.change { Learning.excludeEvent(it, e.id) }; excluding = null } } }
    editing?.let { m -> AlertDialog(onDismissRequest = { editing = null }, title = { Text("修订学习判断") }, text = { Field(editedText, "基于证据的修订", { editedText = it }, 4) },
        confirmButton = { TextButton({ vm.action {
            val revised = m.copy(text = editedText, userEdited = true, updatedAt = now())
            vm.repo.change { Learning.validateCandidate(it, revised); it.copy(memories = it.memories.map { old -> if (old.id == m.id) revised else old }, messages = Learning.invalidateSummaries(it), preferences = it.preferences.copy(contextEpoch = now())) }; editing = null
        } }) { Text("保存修订") } }, dismissButton = { TextButton({ editing = null }) { Text("取消") } }) }
}

@Composable fun ReviewScreen(vm: StudyViewModel, s: Snapshot, open: (String) -> Unit) {
    var minutes by rememberSaveable { mutableStateOf(s.preferences.reviewMinutes.toString()) }; var topic by rememberSaveable { mutableStateOf("") }
    var sessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var summaryMode by rememberSaveable { mutableStateOf("本周") }; var maxEvents by rememberSaveable { mutableStateOf("24") }
    var startDate by rememberSaveable { mutableStateOf(java.time.LocalDate.now().minusDays(7).toString()) }
    var endDate by rememberSaveable { mutableStateOf(java.time.LocalDate.now().toString()) }
    val session = s.reviews.find { it.id == sessionId }; val ai by vm.ai.state.collectAsStateWithLifecycle()
    Page {
        Text("按此刻的时间来", style = MaterialTheme.typography.headlineSmall)
        Text("没有逾期，也不需要补债。挑几道值得再想一遍的题。")
        Choices(listOf("5", "15", "30"), minutes) { minutes = it }
        Field(minutes, "当前可用分钟（1–180）", { minutes = it }); Field(topic, "知识点（留空为全部）", { topic = it })
        Button({ vm.action {
            val n = minutes.toIntOrNull() ?: error("请输入有效分钟数")
            val choices = ReviewPlanner.choose(s, n, topic)
            require(choices.isNotEmpty()) { "当前没有匹配题目，试试其他知识点；未核验变式不会自动入池" }
            val review = ReviewSession(itemIds = choices.map { it.item.id }, minutes = n, topic = topic)
            vm.repo.change { it.copy(reviews = it.reviews + review, preferences = it.preferences.copy(reviewMinutes = n)) }; sessionId = review.id
        } }) { Text(if (session == null) "挑选本次题池" else "重新挑选") }
        session?.let { current ->
            val pending = current.itemIds.filter { it !in current.completedIds && it !in current.skippedIds }
            Text("本次 ${current.itemIds.size} 题 · 已记录 ${current.completedIds.size} 题")
            if (pending.isEmpty()) EmptyState("这次到这里就好", "随时可以再选一组题目，不产生待补任务。")
            pending.forEach { id ->
                val item = s.item(id); ItemCard(item, s) { open(id) }
                Text(ReviewPlanner.choose(s, 180, "", excluded = s.items.filter { it.id != id }.map { it.id }.toSet()).firstOrNull()?.reason ?: "本次自主选择", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({ vm.action { vm.repo.change { it.copy(reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(skippedIds = (r.skippedIds + id).distinct()) else r }) } } }) { Text("跳过") }
                    TextButton({ vm.action { vm.repo.change { it.copy(items = it.items.map { q -> if (q.id == id) q.copy(deferredUntil = now() + 86_400_000) else q },
                        reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(skippedIds = (r.skippedIds + id).distinct()) else r }) } } }) { Text("暂缓一天") }
                    TextButton({ vm.action {
                        val replacement = ReviewPlanner.choose(s, 5, current.topic, excluded = current.itemIds.toSet()).firstOrNull()?.item ?: error("暂无其他匹配题目")
                        vm.repo.change { it.copy(reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(itemIds = r.itemIds + replacement.id, skippedIds = (r.skippedIds + id).distinct()) else r }) }
                    } }) { Text("换题") }
                }
                Choices(listOf(EvidenceKind.STUCK, EvidenceKind.SELF_UNDERSTOOD, EvidenceKind.INDEPENDENT_CORRECT).map { it.label() }, "") { label -> vm.action {
                    val kind = EvidenceKind.entries.first { it.label() == label }
                    vm.repo.change { Learning.append(it, LearningEvent(itemId = id, kind = kind, detail = "本次复习，用户记录：$label")).let { updated ->
                        updated.copy(reviews = updated.reviews.map { r -> if (r.id == current.id) r.copy(completedIds = (r.completedIds + id).distinct()) else r }) } }
                } }
            }
        }
        SheetCard("有依据的学习总结") {
            Choices(listOf("本周", "最近次数", "自定义范围"), summaryMode) { summaryMode = it }
            if (summaryMode == "自定义范围") { Field(startDate, "起始日期 YYYY-MM-DD", { startDate = it }); Field(endDate, "结束日期 YYYY-MM-DD", { endDate = it }) }
            Field(maxEvents, "最近事件上限（1–24）", { maxEvents = it })
            Button({ vm.action {
                val zone = java.time.ZoneId.systemDefault()
                val start = when(summaryMode) { "本周" -> java.time.LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
                    "最近次数" -> 0L; else -> runCatching { java.time.LocalDate.parse(startDate).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrElse { error("请按 YYYY-MM-DD 输入起始日期") } }
                val end = if (summaryMode == "自定义范围") runCatching { java.time.LocalDate.parse(endDate).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1 }.getOrElse { error("请按 YYYY-MM-DD 输入结束日期") } else now()
                vm.ai.summary(start, maxEvents.toIntOrNull() ?: error("请输入事件数量"), end)
            } }, enabled = !ai.running) { Text("根据有效记录总结") }
            if (ai.task == TaskKind.SUMMARY) { Text(ai.status); if (ai.error.isNotEmpty()) Text(ai.error); if (ai.partial.isNotBlank()) MathText(ai.partial, true) }
            if (ai.running) TextButton(vm.ai::cancel) { Text("取消请求") }
        }
        s.messages.filter { it.task == TaskKind.SUMMARY }.takeLast(5).reversed().forEach { message -> SheetCard("总结 · ${dateLabel(message.time)}") {
            if (message.status != "完成") Text(message.status, color = MaterialTheme.colorScheme.error)
            MathText(message.text); message.citations.forEach { id -> TextButton({ open(id) }) { Text("依据：${s.item(id).title}") } }
        } }
    }
}
