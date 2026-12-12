package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import kotlinx.serialization.decodeFromString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun sTaskComplete(vm: StudyViewModel, id: String?) = vm.state.value.tasks.any { it.id == id && it.status == TaskStatus.COMPLETED }

fun EvidenceKind.label() = when(this) { EvidenceKind.ATTEMPT -> "一次尝试"; EvidenceKind.STUCK -> "仍有卡点"; EvidenceKind.SELF_UNDERSTOOD -> "自述看懂"; EvidenceKind.INDEPENDENT_CORRECT -> "自述独立做对"; EvidenceKind.CORRECTION -> "错误修正" }

internal fun ReadingList.VariantPanel(vm: StudyViewModel, item: Item, ai: cn.shishu.study.AiState, open: (String) -> Unit) {
    card("variant:${item.id}:${ai.taskId}", "同一思路，换个角度") {
        section {
        Text("生成的练习需人工核验，不会自动进入可靠复习题池。")
        OutlinedButton({ vm.ai.variant(item.id) }, enabled = !ai.running) { Text("生成一道变式并独立复核") }
        }
        if (ai.itemId == item.id && ai.task == TaskKind.VARIANT) {
            section {
            Text(ai.status); if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
            if (ai.running) TextButton(vm.ai::cancel) { Text("取消") }
            }
            ai.variant?.let { variant ->
                section { Text("AI 生成 · 待核验", color = MaterialTheme.colorScheme.tertiary); Text("目标：${variant.trainingGoal}") }
                body(variant.text, readerSource("variant", item.id, ai.taskId, "body"))
                gate("answer", "参考答案与复核") {
                    body(variant.answer, readerSource("variant", item.id, ai.taskId, "answer"))
                    if (ai.review.isNotBlank()) body("模型复核（非保证）：\n${ai.review}", readerSource("variant", item.id, ai.taskId, "review"))
                }
                section { Button({ vm.action {
                    val taskId = requireNotNull(ai.taskId)
                    vm.repo.change { TaskResults.saveVariant(it, taskId) }; open(TaskResults.variantItemId(taskId))
                } }, enabled = !ai.running && sTaskComplete(vm, ai.taskId)) { Text("确认保存为待核验练习") } }
            }
        }
    }
}

@Composable fun ColumnScope.TutoringPanel(vm: StudyViewModel, s: Snapshot, item: Item, chat: () -> Unit) {
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    var assessedTopics by remember(item.id) { mutableStateOf(emptyList<String>()) }
    val sitting = remember(s, item.id) { AutomaticMethods.currentSitting(s, item.id) }
    var hintUsed by remember(item.id, sitting) { mutableStateOf(false) }
    var detail by rememberSaveable(item.id) { mutableStateOf("") }
    var result by rememberSaveable(item.id) { mutableStateOf<EvidenceKind?>(null) }
    TextButton(chat) { Text("查看本题讨论（${s.messages.count { it.itemId == item.id }} 条）") }
    SheetCard("记录这次学习") {
        Text("学习日志本身不证明用了哪种方法。方法观察还必须能定位到实际作答步骤。", style = MaterialTheme.typography.bodySmall)
        TopicSelection(s, item.id, assessedTopics) { assessedTopics = it }
        Row { Checkbox(hintUsed, { hintUsed = it }); Text(if (sitting != null) "这次已收录的作答用过提示" else "这次用过提示", Modifier.padding(top = 12.dp)) }
        Field(detail, "本次尝试、卡点或修正依据", { detail = it.take(6000) }, 2)
        Choices(EvidenceKind.entries.map { it.label() }, result?.label().orEmpty()) { label -> result = EvidenceKind.entries.first { it.label() == label } }
        Button({ result?.let { kind -> vm.action {
            vm.repo.change { Learning.append(it, LearningEvent(itemId = item.id, kind = kind, detail = detail.ifBlank { "用户记录：${kind.label()}" }, topicIds = assessedTopics, hintLevel = if (hintUsed) 1 else 0), forSitting = sitting.takeIf { hintUsed }) }
            detail = ""; result = null; vm.notice.value = "已记录本次表现，可在学习记忆中修订或排除"
        } } }, enabled = result != null) { Text("保存学习记录") }
        OutlinedButton({ vm.ai.memory(item.id) }, enabled = !ai.running && s.preferences.memoryEnabled) { Text("根据本题事件提出 AI 记忆候选") }
        if (ai.itemId == item.id && ai.task == TaskKind.MEMORY) {
            Text(ai.status); if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
        }
    }
}

internal fun ReadingList.MemoryCandidate(vm: StudyViewModel, item: Item, state: Snapshot, ai: cn.shishu.study.AiState) {
    if (ai.itemId != item.id || ai.task != TaskKind.MEMORY) return
    val candidate = ai.memory ?: return
    card("candidate:${ai.taskId}", "AI 记忆候选") {
        body(candidate.text, readerSource("candidate", item.id, ai.taskId))
        candidate.eventIds.forEach { id -> state.events.find { it.id == id }?.let { event ->
            body("依据：${event.kind.label()} · ${event.detail}", readerSource("candidate", item.id, ai.taskId, id))
        } }
        section {
            TextButton({ vm.action { vm.repo.change { TaskResults.acceptMemory(it, requireNotNull(ai.taskId)) } } }) { Text("确认保存此判断") }
            TextButton({ vm.ai.consumed(TaskKind.MEMORY, item.id) }) { Text("丢弃候选") }
        }
    }
}

@Composable fun ChatScreen(vm: StudyViewModel, s: Snapshot, itemId: String?, open: (String) -> Unit) {
    var mode by rememberSaveable(itemId) { mutableStateOf(if (itemId == null) TaskKind.SEARCH else TaskKind.HINT) }
    val group = LocalEditorPage.current.group
    val ai by vm.ai.state.collectAsStateWithLifecycle()
    val messages = s.messages.filter { it.itemId == itemId && it.task in setOf(TaskKind.HINT, TaskKind.EXPLAIN, TaskKind.ANALYZE, TaskKind.SEARCH, TaskKind.CHECK) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingPage(Modifier.weight(1f).fillMaxWidth(), PaddingValues(vertical = 8.dp)) {
            block("mode") { Choices(if (itemId == null) listOf(TaskKind.SEARCH, TaskKind.HINT).map { it.label() } else listOf(TaskKind.HINT, TaskKind.ANALYZE, TaskKind.EXPLAIN).map { it.label() }, mode.label()) {
            label -> mode = TaskKind.entries.first { it.label() == label }
            } }
            if (messages.isEmpty()) block("empty") { EmptyState(if (itemId == null) "全局助手" else "从一个小提示开始", if (itemId == null) "例如：找出与导数有关的题目。检索使用受控本地工具。" else "选择你需要的帮助程度。完整讲解会直接给出；原图不清时请先校正题干。") }
            val active = s.tasks.filter { it.status == TaskStatus.RUNNING }.associateBy { it.responseId }
            messages.forEach { message ->
                val activeTask = active[message.id]
                ChatMessageCard(message, activeTask, !ai.running, { vm.ai.chat(message.task, itemId, message.text) }) {
                    message.citations.forEach { id -> TextButton({ open(id) }) { Text("查看依据：${s.item(id).title}") } }
                }
            }

            if (ai.itemId == itemId) block("status") { Column {
                if (ai.status.isNotBlank()) Text(ai.status, style = MaterialTheme.typography.bodySmall)
                if (ai.error.isNotBlank()) Text(ai.error, color = MaterialTheme.colorScheme.error)
                if (ai.error.isNotBlank() && ai.task in listOf(TaskKind.HINT, TaskKind.EXPLAIN, TaskKind.ANALYZE, TaskKind.SEARCH)) TextButton({ vm.ai.chat(ai.task, itemId, ai.request) }, enabled = !ai.running) { Text("重试上次请求") }
            } }
            if (ai.running) block("cancel") { Row { CircularProgressIndicator(Modifier.size(24.dp)); TextButton(vm.ai::cancel) { Text("取消请求") } } }
        }
        ChatRequestBar(group, mode, ai.running) { task, request, queued -> vm.ai.chat(task, itemId, request, queued) }
    }
}

@Composable internal fun ChatRequestBar(group: EditorGroup, mode: TaskKind, running: Boolean, send: (TaskKind, String, (Boolean) -> Unit) -> Unit) {
    val question = group.bind("request", "本次请求", "", 6000)
    val serial = question.draft.serial
    CompactEditor(question, maxLines = 4) {
        Button({
            val ticket = question.draft.beginSend(serial) ?: return@Button
            val request = ticket.text.ifBlank { when(mode) { TaskKind.HINT -> "只给一点提示"; TaskKind.EXPLAIN -> "请完整讲解"; TaskKind.ANALYZE -> "请分析我填写的作答过程"; else -> "" } }
            val actualMode = if (mode == TaskKind.HINT && Regex("(请|我要|想看|给我).{0,3}完整(解析|讲解|解答)|^完整(解析|讲解|解答)").containsMatchIn(request)) TaskKind.EXPLAIN else mode
            send(actualMode, request) { saved -> question.draft.endSend(ticket, saved) }
        }, enabled = !running && question.draft.ready && !question.draft.sending) { Text("发送") }
    }
    EditorOverlay(group, listOf(question))
}

internal fun ReadingList.ChatMessageCard(message: Message, activeTask: StudyTask?, canResend: Boolean, resend: () -> Unit,
    title: String = if (message.role == "user") "我的请求" else "拾数 · ${message.task.label()}", citations: @Composable () -> Unit) {
    card("message:${message.id}", title) {
        if (message.status != "完成" || activeTask != null) section {
            if (message.status != "完成") Text(message.status, color = MaterialTheme.colorScheme.error)
            if (activeTask != null) TaskWaiting(activeTask)
        }
        if (message.review.isNotBlank()) body(message.review, readerSource("message", message.id, "review"))
        body(message.text.ifBlank { "暂未收到内容，正在等待处理…" }, message.readerSource(), streaming = activeTask != null)
        if (message.role == "user") section { TextButton(resend, enabled = canResend) { Text("再次发送此请求") } }
        if (message.citations.isNotEmpty()) section { citations() }
    }
}

@Composable fun MemoryScreen(vm: StudyViewModel, s: Snapshot, open: (String) -> Unit) {
    var removing by remember { mutableStateOf<Memory?>(null) }; var excluding by remember { mutableStateOf<LearningEvent?>(null) }
    var editing by remember { mutableStateOf<Memory?>(null) }; var editedText by remember { mutableStateOf("") }
    val orderedEvents = backgroundValue(emptyList<LearningEvent>(), s.events) { s.events.sortedByDescending { it.time } }
    ReadingPage {
        block("heading") {
        Text("学习记忆", style = MaterialTheme.typography.headlineSmall)
        Text(if (s.preferences.memoryEnabled) "仅根据可追溯学习事件形成判断，随新表现修订。" else "个性化记忆已关闭，后续请求不读取画像；题库与原始记录保留。")
        if (s.memories.isEmpty()) EmptyState("暂时没有学习判断", "收录资料不会生成薄弱点。记录一次实际尝试后，才会产生带证据的判断。")
        }
        cards.items(s.memories, key = { "memory:${it.id}" }, title = { if (it.userEdited) "用户已确认或修订 · 优先保留" else "可修订学习判断" }) { memory ->
            body(memory.text, readerSource("memory", memory.id))
            section { Text(dateLabel(memory.updatedAt), style = MaterialTheme.typography.bodySmall)
                TextButton({ open(memory.itemId) }) { Text("来源题目：${s.item(memory.itemId).title}") } }
            memory.eventIds.forEach { id -> s.events.find { it.id == id }?.let { event -> body("证据 ${id.take(8)} · ${event.kind.label()}：${event.detail}", readerSource("memory", memory.id, id)) } }
            section { Row { TextButton({ editing = memory; editedText = memory.text }) { Text("修订") }; TextButton({ removing = memory }) { Text("删除判断") } } }
        }
        block("events-title") { Text("原始学习事件", style = MaterialTheme.typography.titleLarge) }
        cards.items(orderedEvents, key = { "event:${it.id}" }, title = { "${it.kind.label()} · ${dateLabel(it.time)}" }) { event ->
            body(event.detail, readerSource("event", event.id)); section { TextButton({ open(event.itemId) }) { Text("查看题目") }; EventActions(vm, s, event) }
        }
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
    val index = LocalLibrary.current.index
    val reviewReasons = backgroundValue(emptyMap<String, String>(), index, session) {
        session?.itemIds.orEmpty().associateWith { id -> when(index.rows[id]?.state) {
            LearningState.STUCK -> "最近仍有卡点"; LearningState.UNDERSTOOD -> "自述理解后还未独立验证"
            LearningState.VERIFIED -> "独立做对后的间隔回看"; else -> "本次自主选择" } }
    }
    ReadingPage {
        block("choose") {
        Text("按此刻的时间来", style = MaterialTheme.typography.headlineSmall)
        Text("挑几道值得再想一遍的题，不设固定日期。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Choices(listOf("5", "15", "30"), minutes) { minutes = it }
        Field(minutes, "当前可用分钟（1–180）", { minutes = it }); Field(topic, "知识点（留空为全部）", { topic = it })
        Button({ vm.action {
            val n = minutes.toIntOrNull() ?: error("请输入有效分钟数")
            val choices = withContext(Dispatchers.Default) { ReviewPlanner.choose(s, n, topic) }
            require(choices.isNotEmpty()) { "当前没有匹配题目，试试其他知识点；未核验变式不会自动入池" }
            val review = ReviewSession(itemIds = choices.map { it.item.id }, minutes = n, topic = topic)
            vm.repo.change { it.copy(reviews = it.reviews + review, preferences = it.preferences.copy(reviewMinutes = n)) }; sessionId = review.id
        } }) { Text(if (session == null) "挑选本次题池" else "重新挑选") }
        }
        session?.let { current ->
            val pending = current.itemIds.filter { it !in current.completedIds && it !in current.skippedIds }
            block("session") { Text("本次 ${current.itemIds.size} 题 · 已记录 ${current.completedIds.size} 题")
            if (pending.isEmpty()) EmptyState("这次到这里就好", "随时可以再选一组题目，不产生待补任务。")
            }
            items(pending, key = { it }, contentType = { "review" }) { id ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val item = s.item(id); ItemCard(item) { open(id) }
                Text(reviewReasons[id] ?: "本次自主选择", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({ vm.action { vm.repo.change { it.copy(reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(skippedIds = (r.skippedIds + id).distinct()) else r }) } } }) { Text("跳过") }
                    TextButton({ vm.action { vm.repo.change { it.copy(items = it.items.map { q -> if (q.id == id) q.copy(deferredUntil = now() + 86_400_000) else q },
                        reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(skippedIds = (r.skippedIds + id).distinct()) else r }) } } }) { Text("暂缓一天") }
                    TextButton({ vm.action {
                        val replacement = withContext(Dispatchers.Default) { ReviewPlanner.choose(s, 5, current.topic, excluded = current.itemIds.toSet()).firstOrNull()?.item } ?: error("暂无其他匹配题目")
                        vm.repo.change { it.copy(reviews = it.reviews.map { r -> if (r.id == current.id) r.copy(itemIds = r.itemIds + replacement.id, skippedIds = (r.skippedIds + id).distinct()) else r }) }
                    } }) { Text("换题") }
                }
                val attempts = visibleMethodAttempts(s, item.id)
                MethodPanel(vm,s,item,attempts) { open(id) }
                if (attempts.isNotEmpty()) TextButton({ open(id) }) { Text("查看原题的作答引文与纠错记录") }
                var topics by remember(id) { mutableStateOf(emptyList<String>()) }
                TopicSelection(s, id, topics) { topics = it }
                Choices(listOf(EvidenceKind.STUCK, EvidenceKind.SELF_UNDERSTOOD, EvidenceKind.INDEPENDENT_CORRECT).map { it.label() }, "") { label -> vm.action {
                    val kind = EvidenceKind.entries.first { it.label() == label }
                    vm.repo.change { Learning.append(it, LearningEvent(itemId = id, kind = kind, detail = "本次复习，用户记录：$label", topicIds = topics)).let { updated ->
                        updated.copy(reviews = updated.reviews.map { r -> if (r.id == current.id) r.copy(completedIds = (r.completedIds + id).distinct()) else r }) } }
                } }
            }
        }
        }
        block("summary-actions") { SheetCard("有依据的学习总结") {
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
            if (ai.task == TaskKind.SUMMARY) { Text(ai.status); if (ai.error.isNotEmpty()) Text(ai.error) }
            if (ai.running) TextButton(vm.ai::cancel) { Text("取消请求") }
        }
        }
        val summaries = s.messages.filter { it.task == TaskKind.SUMMARY && it.role == "assistant" }.asReversed()
        val current = s.tasks.find { it.id == ai.taskId }?.responseId
        if (ai.task == TaskKind.SUMMARY && ai.partial.isNotBlank() && summaries.none { it.id == current }) {
            card("partial:${ai.taskId}", "本次总结") { body(ai.partial, readerSource("summary", ai.taskId, "partial"), ai.running) }
        }
        summaries.forEach { message ->
            val activeTask = s.tasks.find { it.responseId == message.id && it.status == TaskStatus.RUNNING }
            ChatMessageCard(message, activeTask, false, {}, "总结 · ${dateLabel(message.time)}") {
                message.citations.forEach { id -> TextButton({ open(id) }) { Text("依据：${s.item(id).title}") } }
            }
        }
    }
}
