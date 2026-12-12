package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import coil.compose.AsyncImage

val LocalOpenReview = staticCompositionLocalOf<(String, String?, String?) -> Unit> { { _, _, _ -> } }
private fun ReviewKind.label() = when(this) {
    ReviewKind.TITLE -> "题目标题"; ReviewKind.TEXT -> "题干转录"; ReviewKind.WORK -> "学生作答 / 自述"
    ReviewKind.ANNOTATION -> "教师批注"; ReviewKind.KNOWLEDGE -> "知识关联"; ReviewKind.SEGMENT -> "图片片段与归属"; ReviewKind.ERROR -> "错因与引用"; ReviewKind.METHODS -> "涉及 / 可用方法"; ReviewKind.METHOD_ATTEMPT -> "同次尝试的方法归属与表现"
}
private fun ReviewState.label() = when(this) {
    ReviewState.PENDING -> "未核对"; ReviewState.CORRECT -> "认可"; ReviewState.REJECTED -> "有误 / 不成立"; ReviewState.UNSURE -> "仍不确定"
}

internal class ReviewFeedback(group: EditorGroup, private val id: String, initial: String,
    private val latest: () -> String, private val enqueue: (suspend () -> Unit) -> Unit,
    private val change: suspend ((Snapshot) -> Snapshot) -> Unit) {
    val field = group.bind("feedback:$id", "本轮核对反馈", initial, 6000, ::write)
    fun refresh() { field.draft.observe(latest()) }
    private fun write(edit: DraftWrite) = enqueue {
        val draft = edit.owner
        if (!draft.pending(edit)) return@enqueue
        if (draft.conflict != null) { draft.failed(edit, latest()); return@enqueue }
        val expected = draft.stored
        try {
            change { snapshot ->
                require(Dialogues.get(snapshot, id).draft == expected) { "反馈原文已改变，未覆盖" }
                Dialogues.draft(snapshot, id, edit.text)
            }
            draft.acknowledge(edit)
        } catch (failure: Exception) { draft.failed(edit, latest()); throw failure }
    }
    fun send(version: Long, done: () -> Unit) {
        val draft = field.draft
        if (draft.committed.isBlank()) return
        val ticket = draft.beginSend(version) ?: return
        enqueue {
            var saved = false
            try {
                change { snapshot ->
                    require(Dialogues.get(snapshot, id).draft == ticket.text) { "草稿尚未同步，请核对后再发" }
                    Dialogues.send(snapshot, id)
                }
                saved = true; done()
            } finally { draft.endSend(ticket, saved); refresh() }
        }
    }
}

@Composable internal fun ReviewFeedbackEntry(group: EditorGroup, dialogue: ReviewDialogue, latest: () -> String,
    enqueue: (suspend () -> Unit) -> Unit, change: suspend ((Snapshot) -> Snapshot) -> Unit, available: Boolean, configured: Boolean,
    sent: () -> Unit, layout: @Composable (@Composable () -> Unit) -> Unit) {
    val feedback = remember(group, dialogue.id) { ReviewFeedback(group, dialogue.id, dialogue.draft, latest, enqueue, change) }
    SideEffect { feedback.refresh() }
    layout { ReviewFeedbackCard(feedback, available, configured, sent) }
    EditorOverlay(group, listOf(feedback.field))
}

@Composable private fun ReviewFeedbackCard(feedback: ReviewFeedback, available: Boolean, configured: Boolean, sent: () -> Unit) {
    val draft = feedback.field.draft
    val version = draft.serial
    SheetCard("告诉AI哪里对、哪里不对") {
        CompactEditor(feedback.field, 2)
        Text("${draft.value.text.length}/6000 · 草稿自动保存在本机", style = MaterialTheme.typography.bodySmall)
        if (!configured) Text("尚未配置核对模型，仍可手动逐项核对；联网请求会等待配置。", style = MaterialTheme.typography.bodySmall)
        Button({ if (available) feedback.send(version, sent) }, enabled = available && draft.ready && !draft.sending && draft.committed.isNotBlank()) { Text("发送本轮反馈（一次请求）") }
        Text("需要完整讲解时，请回资料页选择“完整讲解”。", style = MaterialTheme.typography.bodySmall)
    }
}

private class ReviewForm(val field: ReviewField, val revision: Long, initial: ReviewValue) : EditorForm() {
    var value by mutableStateOf(initial)
}

internal fun EditorPage.beginReview(dialogue: ReviewDialogue, field: ReviewField) {
    form = ReviewForm(field, dialogue.revision, dialogue.edits.find { it.change.fieldId == field.id }?.change?.after ?: field.value)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ReviewScreen(vm: StudyViewModel, s: Snapshot, id: String, openItem: (String) -> Unit) {
    val d = s.dialogues.find { it.id == id }
    if (d == null) { Page { EmptyState("核对来源已删除", "请返回当前资料重新打开分析。") }; return }
    val methodFields = d.fields.filter { it.kind == ReviewKind.METHOD_ATTEMPT }
    if (methodFields.isNotEmpty()) {
        val visible = visibleMethodAttempts(s, d.itemId)
        if (!s.preferences.memoryEnabled || methodFields.any { field -> field.value.performances.any { it.source != null } &&
            visible.none { it.id == field.attemptId && it.performances == field.value.performances && it.revision == field.attemptRevision } }) {
            Page { EmptyState("方法记录暂不展示", "只展示当前获授权且仍能定位到作答的记录。")
                TextButton({ openItem(d.itemId) }) { Text("返回题目和学生原文") } }; return
        }
    }
    var tab by rememberSaveable(id) { mutableStateOf("核对项") }
    val page = LocalEditorPage.current
    var selection by remember(id) { mutableStateOf(emptySet<String>()) }
    var unlocking by remember(id) { mutableStateOf<ReviewField?>(null) }
    var applying by remember(id) { mutableStateOf<ReviewConfirmation?>(null) }
    var saving by remember(id) { mutableStateOf(false) }
    var showImages by remember { mutableStateOf(false) }
    val current = backgroundValue(false, s.items, s.links, s.captures, s.preferences.contextEpoch, d) { Dialogues.current(s, d) }
    val rows = backgroundValue(emptyList<ReviewRow>(), d.fields, d.edits) { d.rows() }
    val turns = backgroundValue(emptyList<ReviewTurn>(), s.reviewTurns, id) { s.reviewTurns.filter { it.dialogueId == id } }
    val tasks = backgroundValue(emptyList<StudyTask>(), s.tasks, id) { s.tasks.filter { it.dialogueId == id }.sortedByDescending { it.createdAt } }
    val active = tasks.firstOrNull { it.status !in TaskQueue.terminal }
    val raw = backgroundValue<Message?>(null, s.messages, tasks) { s.messages.filter { m -> tasks.any { it.responseId == m.id } }.lastOrNull() }
    val history = backgroundValue(emptyList<Pair<ReviewApplication, String>>(), d.applications) { d.applications.asReversed().flatMap { app -> app.requestedIds.map { app to it } } }
    val latest = backgroundValue(emptyMap<String, ReviewResult>(), d.applications) { buildMap { d.applications.forEach { putAll(it.results) } } }
    fun verdict(f: ReviewField, state: ReviewState) { vm.captureAction {
        vm.repo.change { Dialogues.decide(it, id, f.id, state) }; selection = selection + f.id
    } }
    ReviewFeedbackEntry(page.group, d, { vm.state.value.dialogues.find { it.id == id }?.draft.orEmpty() }, vm::captureAction, vm.repo::change,
        current && (active == null || active.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED)), runCatching { s.provider(TaskKind.REVIEW) }.isSuccess, { tab = "对话" }) { feedback -> ReadingPage {
        block("source") {
            Text("把判断，一项项核对清楚", style = MaterialTheme.typography.headlineSmall)
            Text(s.items.find { it.id == d.itemId }?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text("来源输入 v${d.inputVersion} · 候选 v${d.revision} · ${d.fields.count { it.applied == ReviewState.CORRECT }}项已认可 · ${d.fields.count { it.applied == ReviewState.REJECTED }}项已否定", style = MaterialTheme.typography.bodySmall)
            Text("发送只生成提议。选择具体项目并确认应用后，才更新资料、分析与有效证据。数学判断仍需核验，自述看懂不等于独立做对。", style = MaterialTheme.typography.bodySmall)
            if (d.targets.size > 1) Text("这是多题页。可在结果中打开已收的题；这里仅处理选中的反馈。原页保留，错因不复制给其他题。", color = MaterialTheme.colorScheme.tertiary)
            FlowRow {
                TextButton({ openItem(d.itemId) }) { Text("查看来源资料") }
                if (d.images.isNotEmpty()) TextButton({ showImages = !showImages }) { Text(if(showImages) "收起有效图片" else "对照有效裁剪图") }
            }
            if (!current) {
                if (d.invalidReason.isNotBlank()) Text(d.invalidReason, color = MaterialTheme.colorScheme.error)
                Text("来源或权限已变化，旧提议不能应用。若只是记忆/备份状态变化，可重新载入；真正改图改题需重新分析。", color = MaterialTheme.colorScheme.error)
                TextButton({ vm.captureAction { vm.repo.change { Dialogues.renew(it, id) }; selection = emptySet() } }) { Text("重新载入有效来源（清除未应用提议）") }
            }
        }
        if (d.sourceNotes.isNotEmpty()) gate("notes:${d.id}", "来源中的待核验说明", "与原候选一起保留") {
            card("notes:${d.id}", "待核验说明") { body(d.sourceNotes.joinToString("\n"), readerSource("dialogue", d.id, "sourceNotes")) }
        }
        if (showImages) items(d.images, key = { "image:${it.mediaId}" }, contentType = { "review-image" }) { source ->
            Column { Text("仅显示当前确认范围 · 裁剪 v${source.cropVersion}", style = MaterialTheme.typography.labelMedium)
                AsyncImage(model = vm.repo.mediaFile(source.effectiveMediaId), contentDescription = "核对有效图片", modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) }
        }
        block("feedback") { feedback() }
        if (active != null) block("request") {
            SheetCard("本轮 · ${active.status.label()}") {
                if (active.status == TaskStatus.RUNNING) { LinearProgressIndicator(Modifier.fillMaxWidth()); TaskWaiting(active) }
                if (active.error.isNotBlank()) Text(active.error)
                TextButton({ vm.captureAction { vm.scheduler.stop(active.id) } }) { Text("只取消当前请求，保留核对资料") }
                if (active.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED, TaskStatus.INTERRUPTED, TaskStatus.WAITING_CONFIG)) TextButton({ vm.captureAction { vm.repo.change { TaskQueue.retry(it, active.id) } } }) { Text("手动重试（可能再次计费）") }
            }
        }
        block("tabs") { Choices(listOf("核对项", "对话", "应用历史"), tab) { tab = it } }
        if (tab == "核对项") {
            block("apply") {
                Text("AI提议 ${d.edits.size} 项 · 待应用选择 ${selection.size} 项", style = MaterialTheme.typography.titleMedium)
                Text("每项先选认可、有误或不确定，再应用。未选项保持原值；有误/不确定的错因会退出有效证据。", style = MaterialTheme.typography.bodySmall)
                d.applications.lastOrNull()?.let { Text("上次确认：${it.summary()}") }
                Button({ applying = ReviewConfirmation.freeze(d, selection) }, enabled = current && selection.isNotEmpty()) { Text("核对选中范围并应用") }
            }
            cards.items(rows, key = { "field:${it.field.id}" }, title = { row ->
                "${row.field.problemIndex()?.plus(1)?.let { "本页第${it}处 · " }.orEmpty()}${row.field.kind.label()}"
            }) { row ->
                val f = row.field
                section {
                    Row { Checkbox(f.id in selection, { chosen -> selection = if(chosen) selection + f.id else selection - f.id }, enabled = current)
                        Text("当前选择：${f.state.label()} · ${if(f.locked) "已保护，修改前需解锁" else "可继续核对"}", Modifier.padding(top = 12.dp)) }
                    latest[f.id]?.let { result -> Text("上次确认：${result.label()} · ${result.reason}", style = MaterialTheme.typography.bodySmall) }
                    val sourceLabel = when (f.origin) {
                        ReviewOrigin.USER_PROVIDED -> "用户提供"
                        ReviewOrigin.USER_REVIEWED_AI -> "用户核对的AI候选"
                        ReviewOrigin.EXISTING -> "已有记录，原来源未标注"
                        ReviewOrigin.AI_CANDIDATE -> "AI候选，尚非人工事实"
                    }
                    Text("来源：$sourceLabel", style = MaterialTheme.typography.labelSmall)
                }
                    val before = readerSource("dialogue", d.id, f.id, "before", f.value.segment?.author?.name, f.problemIndex()?.toString())
                    if(f.kind in setOf(ReviewKind.METHOD_ATTEMPT, ReviewKind.METHODS, ReviewKind.KNOWLEDGE)) ReviewValueText(s,f.value,before) else body(row.before, before)
                    row.edit?.let { edit ->
                        section { HorizontalDivider(); Text("待应用：旧值 ↑ → 新值 ↓", color = MaterialTheme.colorScheme.primary) }
                        val after = readerSource("dialogue", d.id, f.id, "after", edit.change.after.segment?.author?.name, edit.change.after.segment?.problemIndex?.toString())
                        if(f.kind in setOf(ReviewKind.METHOD_ATTEMPT, ReviewKind.METHODS, ReviewKind.KNOWLEDGE)) ReviewValueText(s,edit.change.after,after) else body(row.after.orEmpty(), after)
                        section {
                        Text(edit.change.reason, style = MaterialTheme.typography.bodySmall)
                        if (f.locked && edit.change.after != f.value) Text("与人工确认内容冲突：请先明确解锁，再核对新值。", color = MaterialTheme.colorScheme.error)
                        TextButton({ vm.captureAction { vm.repo.change { Dialogues.discardEdit(it, id, f.id) } } }, enabled = current) { Text("丢弃这条提议") }
                        }
                    }
                section {
                    if (f.id in d.unresolved) Text("AI仍有歧义，需要继续核对", color = MaterialTheme.colorScheme.tertiary)
                    FlowRow {
                        TextButton({ verdict(f, ReviewState.CORRECT) }, enabled = current) { Text(if(row.edit == null) "这一项正确" else "认可新值") }
                        TextButton({ verdict(f, ReviewState.REJECTED) }, enabled = current && !f.locked) { Text("有误") }
                        TextButton({ verdict(f, ReviewState.UNSURE) }, enabled = current && !f.locked) { Text("还不确定") }
                        TextButton({ page.beginReview(d, f) }, enabled = current && !f.locked) { Text("手动修改") }
                        if(f.locked) TextButton({ unlocking = f }, enabled = current) { Text("解锁重核") }
                    }
                }
            }
        } else if (tab == "对话") {
            if (turns.isEmpty()) block("empty-talk") { EmptyState("从一处不确定开始", "例如：只有第三个错因不对。AI会带着当前候选和前序反馈继续核对。") }
            cards.items(turns, key = { "turn:${it.id}" }, title = { if(it.role == "user") "你的反馈" else "AI说明 · 提议未自动应用" }) { turn ->
                body(turn.text, readerSource("dialogue", d.id, turn.id, turn.role))
            }
            raw?.let { message -> gate("raw:${message.id}", "原始响应 / 中断内容", message.status) {
                card("raw:${message.id}", "原始响应") { body(message.text, message.readerSource(), streaming = active?.status == TaskStatus.RUNNING) }
            } }
            if(d.edits.isNotEmpty()) block("pending-link") { Button({ tab = "核对项" }) { Text("查看 ${d.edits.size} 项变化并逐项确认") } }
        } else {
            if(history.isEmpty()) block("empty-history") { EmptyState("尚未应用修订", "对话与草稿不会改变长期评估。") }
            history.forEach { (application, fieldId) ->
                val result = application.results[fieldId]
                card("history:${application.id}:$fieldId", "${d.fields.find { it.id == fieldId }?.kind?.label()} · ${result?.label() ?: "旧记录，无写入明细"}") {
                    section {
                        Text("候选 v${application.revision} · 当时选择：${(application.intent[fieldId] ?: application.decisions[fieldId])?.label()}", style = MaterialTheme.typography.labelMedium)
                        result?.let { Text(it.reason) }
                    }
                    application.changes.find { it.fieldId == fieldId }?.let { change ->
                        section { Text(if (application.origins[fieldId] == ReviewOrigin.USER_PROVIDED) "用户提供" else "核对记录") }
                        ReviewValueText(s,change.before,readerSource("history", d.id, application.id, fieldId, "before"))
                        if (change.before != change.after) {
                            section { Text("↓") }; ReviewValueText(s,change.after,readerSource("history", d.id, application.id, fieldId, "after"))
                        }
                        section { Text(change.reason) }
                    }
                }
            }
        }
    } }
    unlocking?.let { f -> Confirm("解锁这项人工确认？", "仅解除此项保护。当前资料仍保留，新的提议仍需你明确应用。", { unlocking = null }) {
        vm.captureAction { vm.repo.change { Dialogues.unlock(it, id, f.id) }; unlocking = null }
    } }
    applying?.let { request ->
        val selected = d.fields.filter { it.id in request.fieldIds }
        AlertDialog(onDismissRequest = { if (!saving) applying = null }, title = { Text("应用选中的 ${selected.size} 项？") }, text = {
            LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(if (request.revision != d.revision) "候选已变化，请返回重新核对。" else "只确认以下项目；有冲突的关联将保留待处理。确认在本机完成，不发送请求。") }
                items(selected, key = { it.id }) { f -> Text("${f.problemIndex()?.plus(1)?.let { "本页第${it}处 · " }.orEmpty()}${f.kind.label()}：${f.state.label()}") }
            }
        }, confirmButton = { TextButton({
            if (!saving) {
                saving = true
                vm.captureAction { try {
                    val receipt = vm.repo.applyReview(request)
                    selection = selection - receipt.decisions.keys; applying = null; vm.notice.value = receipt.summary()
                } finally { saving = false } }
            }
        }, enabled = !saving && current && request.revision == d.revision) { Text("确认应用这些项目") } }, dismissButton = { TextButton({ applying = null }, enabled = !saving) { Text("继续核对") } })
    }
    ReviewCorrectionDialog(page, s, d, current, vm::captureAction, vm.repo::change) { fieldId -> selection = selection + fieldId }
}

@Composable internal fun ReviewCorrectionDialog(page: EditorPage, snapshot: Snapshot, dialogue: ReviewDialogue, current: Boolean,
    enqueue: (suspend () -> Unit) -> Unit, change: suspend ((Snapshot) -> Snapshot) -> Unit, saved: (String) -> Unit) {
    val form = page.form as? ReviewForm ?: return
    ReviewEditor(snapshot, dialogue, form, current, { if (page.form === form) page.form = null }) { value ->
        if (!form.saving && page.form === form) { form.saving = true; enqueue { try {
            val fieldId = form.field.id
            change { latestSnapshot ->
                val latest = Dialogues.get(latestSnapshot, dialogue.id)
                require(latest.revision == form.revision && latest.fields.any { it.id == fieldId && !it.locked }) { "此项已变化，请取消并重新核对" }
                Dialogues.edit(latestSnapshot, dialogue.id, fieldId, value)
            }; saved(fieldId); if (page.form === form) page.form = null
        } finally { form.saving = false } } }
    }
}

@Composable private fun ReviewEditor(s: Snapshot, d: ReviewDialogue, form: ReviewForm, current: Boolean, close: () -> Unit, save: (ReviewValue) -> Unit) {
    val f = form.field
    var v by form::value
    var picking by remember { mutableStateOf<Int?>(null) }
    val fields = buildMap<String, EditorBinding> {
        fun bind(id: String, label: String, initial: String, limit: Int, update: (String) -> Unit) {
            put(id, form.group.bind(id, label, initial, limit) { update(it.text); it.owner.acknowledge(it) })
        }
        when (f.kind) {
            ReviewKind.TITLE, ReviewKind.TEXT, ReviewKind.WORK, ReviewKind.ANNOTATION -> bind("body", "修订内容", v.text,
                when (f.kind) { ReviewKind.TITLE -> 300; ReviewKind.ANNOTATION -> 30000; else -> 60000 }) { v = v.copy(text = it) }
            ReviewKind.KNOWLEDGE, ReviewKind.METHODS -> put("labels", form.group.bind("labels", "每行一个${if (f.kind == ReviewKind.METHODS) "方法" else "知识点"}（最多20个）", v.labels.joinToString("\n"), Int.MAX_VALUE))
            ReviewKind.METHOD_ATTEMPT -> v.performances.forEachIndexed { index, performance -> bind("method:$index", "原尝试依据", performance.evidence, 2000) { text ->
                v = v.copy(performances = v.performances.mapIndexed { at, old -> if (at == index) old.copy(evidence = text) else old })
            } }
            ReviewKind.SEGMENT -> {
                bind("text", "片段原文", v.segment!!.text, 12000) { v = v.copy(segment = v.segment!!.copy(text = it)) }
                bind("attribution", "归属依据（例如：我确认是老师的订正）", v.segment!!.attribution, 2000) { v = v.copy(segment = v.segment!!.copy(attribution = it)) }
            }
            ReviewKind.ERROR -> {
                bind("quote", "逐字原文引用", v.error!!.quote, 2000) { v = v.copy(error = v.error!!.copy(quote = it)) }
                bind("explanation", "错因解释 / 修订依据", v.error!!.explanation, 2000) { v = v.copy(error = v.error!!.copy(explanation = it)) }
            }
        }
    }
    val writable = current && d.revision == form.revision && d.fields.any { it.id == f.id && !it.locked }
    EditorFormDialog(form, fields.values.toList(), "局部修改 · ${f.kind.label()}", close, {
        TextButton({ val labels = fields["labels"]?.draft?.committed
            save(if (labels == null) v else v.copy(labels = labels.lines().map { it.trim() }.filter { it.isNotBlank() }))
        }, enabled = writable && form.group.ready && !form.saving) { Text("保存待应用修订") }
    }) {
        val intro: @Composable () -> Unit = {
            Text("保存为待应用的用户提供修订，不会立即改画像。", style = MaterialTheme.typography.bodySmall)
            if (!writable) Text("来源或修订版本已变化，不能覆盖。可复制草稿后取消。")
        }
        val single = fields["body"] ?: fields["labels"]
        if (single != null) Column(Modifier.verticalScroll(rememberScrollState())) { intro(); CompactEditor(single, 4) }
        else LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { intro() }
            when(f.kind) {
                ReviewKind.METHOD_ATTEMPT -> {
                    items(v.performances.indices.toList(),key={ "method:$it" },contentType={ "method-correction" }) { i ->
                        val p=v.performances[i]
                        fun update(transform: (MethodPerformance) -> MethodPerformance) { v=v.copy(performances=v.performances.toMutableList().also {it[i]=transform(it[i])}) }
                        Column {
                            Text(s.knowledgePoints.find {it.id==p.methodId}?.name ?: p.methodId)
                            TextButton({picking=i}) {Text("纠正方法归属")}
                            Choices(MethodOutcome.entries.map {it.label()},p.outcome.label()) {label->update { it.copy(outcome=MethodOutcome.entries.first { outcome -> outcome.label()==label }) }}
                            Choices(Assistance.entries.map {it.label()},p.assistance.label()) {label->update { it.copy(assistance=Assistance.entries.first { assistance -> assistance.label()==label }) }}
                            Text(p.basis.label());CompactEditor(fields.getValue("method:$i"), 3)
                        }
                    }
                }
                ReviewKind.SEGMENT -> {
                    val seg = requireNotNull(v.segment)
                    item { CompactEditor(fields.getValue("text"), 3) }
                    item { Choices(MediaRole.entries.filter { it !in setOf(MediaRole.AUTO, MediaRole.MIXED) }.map { it.label() }, seg.role.label()) { label -> v = v.copy(segment = v.segment!!.copy(role = MediaRole.entries.first { it.label() == label })) } }
                    item { Choices(ImageAuthor.entries.map { it.label() }, seg.author.label()) { label -> v = v.copy(segment = v.segment!!.copy(author = ImageAuthor.entries.first { it.label() == label })) } }
                    item { ProblemChoice(d.targets.size, seg.problemIndex) { v = v.copy(segment = v.segment!!.copy(problemIndex = it)) } }
                    item { CompactEditor(fields.getValue("attribution"), 2) }
                }
                ReviewKind.ERROR -> {
                    val error = requireNotNull(v.error)
                    item { Field(error.knowledge, "针对哪个知识", { v = v.copy(error = v.error!!.copy(knowledge = it)) }) }
                    item { Choices(ErrorCategory.entries.map { it.label() }, error.category.label()) { label -> v = v.copy(error = v.error!!.copy(category = ErrorCategory.entries.first { it.label() == label })) } }
                    item { CompactEditor(fields.getValue("quote"), 3) }
                    item { CompactEditor(fields.getValue("explanation"), 3) }
                    item { Choices(QuoteSource.entries.map { it.label() }, error.source.label()) { label -> v = v.copy(error = v.error!!.copy(source = QuoteSource.entries.first { it.label() == label })) } }
                    item { ProblemChoice(d.targets.size, error.problemIndex) { v = v.copy(error = v.error!!.copy(problemIndex = it)) } }
                    items(d.fields.filter { it.kind == ReviewKind.SEGMENT }, key = { it.id }) { sf -> val seg = sf.value.segment!!
                        Row { Checkbox(seg.id in error.segmentIds, { chosen -> val latest = v.error!!; v = v.copy(error = latest.copy(segmentIds = if(chosen) latest.segmentIds + seg.id else latest.segmentIds - seg.id)) }); Text("${seg.problemIndex?.plus(1)?.let { "本页第${it}处" } ?: "待定"}：${seg.text.take(60)}") }
                    }
                }
                else -> Unit
            }
        }
    }
    if(picking!=null) NodePicker(s,"纠正为明确方法",setOf(KnowledgeType.METHOD),{picking=null}) {p->
        val index=requireNotNull(picking);v=v.copy(performances=v.performances.toMutableList().also {it[index]=it[index].copy(methodId=p.id)});picking=null
    }
}
private fun ReadingCard.ReviewValueText(s:Snapshot,value:ReviewValue,source:ReaderSource) {
    if(value.performances.isNotEmpty()) value.performances.forEachIndexed { index, performance ->
        section { Text("${s.knowledgePoints.find { it.id == performance.methodId }?.name} · ${performance.outcome.label()} · ${performance.assistance.label()}") }
        body(performance.evidence, readerSource(source.digest, index.toString()))
        section { Text(performance.basis.label(), style = MaterialTheme.typography.bodySmall) }
    } else if(value.labels.isNotEmpty()) body(value.labels.joinToString("、") { label -> s.knowledgePoints.find { it.id == label }?.let { "${it.name}（${it.id.take(8)}）" } ?: label }, source)
    else body(value.readable(), source)
}
@Composable private fun ProblemChoice(count: Int, selected: Int?, change: (Int?) -> Unit) {
    val labels = listOf("归属待定") + (1..count).map { "本页第${it}处" }
    Choices(labels, selected?.let { "本页第${it+1}处" } ?: "归属待定") { label -> change(labels.indexOf(label).takeIf { it > 0 }?.minus(1)) }
}
private fun QuoteSource.label() = when(this) { QuoteSource.STUDENT_WORK -> "文字作答"; QuoteSource.STUDENT_REPORT -> "学生自述"; QuoteSource.TEACHER_ANNOTATION -> "教师批注"; QuoteSource.EXTRACTED_WORK -> "图片学生片段" }
