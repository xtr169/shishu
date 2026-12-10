package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    LaunchedEffect(id) { vm.captureAction { vm.repo.readTranscriptPreview(id) } }
    var tab by rememberSaveable(id) { mutableStateOf("核对项") }
    var draft by rememberSaveable(id) { mutableStateOf(d.draft) }
    var selection by remember(id) { mutableStateOf(emptySet<String>()) }
    var editing by remember(id) { mutableStateOf<ReviewField?>(null) }
    var unlocking by remember(id) { mutableStateOf<ReviewField?>(null) }
    var applying by remember(id) { mutableStateOf<ReviewConfirmation?>(null) }
    var saving by remember(id) { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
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
    LazyPage {
        block("source") {
            Text("把判断，一项项核对清楚", style = MaterialTheme.typography.headlineSmall)
            Text(s.items.find { it.id == d.itemId }?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
            Text("来源输入 v${d.inputVersion} · 候选 v${d.revision} · ${d.fields.count { it.applied == ReviewState.CORRECT }}项已认可 · ${d.fields.count { it.applied == ReviewState.REJECTED }}项已否定", style = MaterialTheme.typography.bodySmall)
            Text("发送只生成提议。选择具体项目并确认应用后，才更新资料、分析与有效证据。数学判断仍需核验，自述看懂不等于独立做对。", style = MaterialTheme.typography.bodySmall)
            if (d.sourceNotes.isNotEmpty()) ExpandSection("来源中的待核验说明", "与原候选一起保留") { MathText(d.sourceNotes.joinToString("\n")) }
            if (d.targets.size > 1) Text("这是多题页：按题号局部保存子题；原始页及尚未解决项保留，错因不复制给其他题。", color = MaterialTheme.colorScheme.tertiary)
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
        if (showImages) items(d.images, key = { "image:${it.mediaId}" }, contentType = { "review-image" }) { source ->
            Column { Text("仅显示当前确认范围 · 裁剪 v${source.cropVersion}", style = MaterialTheme.typography.labelMedium)
                AsyncImage(model = vm.repo.mediaFile(source.effectiveMediaId), contentDescription = "核对有效图片", modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) }
        }
        block("feedback") {
            SheetCard("告诉AI哪里对、哪里不对") {
                OutlinedTextField(draft, { if(it.length <= 6000) { draft = it; val value = it; vm.captureAction { vm.repo.change { Dialogues.draft(it, id, value) } } } },
                    label = { Text("例如：这里是x²−1；红笔是老师的") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                    supportingText = { Text("${draft.length}/6000 · 草稿自动保存在本机") })
                if (runCatching { s.provider(TaskKind.REVIEW) }.isFailure) Text("尚未配置核对模型，仍可手动逐项核对；联网请求会等待配置。", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { sending = true; val feedback = draft; vm.captureAction {
                    try { vm.repo.change { Dialogues.send(Dialogues.draft(it, id, feedback), id) }; draft = ""; tab = "对话" }
                    finally { sending = false }
                } }, enabled = current && !sending && draft.isNotBlank() && (active == null || active.status in setOf(TaskStatus.FAILED, TaskStatus.PAUSED))) { Text("发送本轮反馈（一次请求）") }
                Text("需要完整讲解时，请回资料页选择“完整讲解”。", style = MaterialTheme.typography.bodySmall)
            }
        }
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
            items(rows, key = { it.field.id }, contentType = { it.field.kind }) { row ->
                val f = row.field
                SheetCard("${f.problemIndex()?.plus(1)?.let { "本页第${it}处 · " }.orEmpty()}${f.kind.label()}") {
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
                    if(f.kind==ReviewKind.METHOD_ATTEMPT) MethodReviewText(s,f.value) else if(f.kind==ReviewKind.METHODS) Text(f.value.labels.joinToString("、") { MethodCatalog.resolve(s.knowledgePoints,it)?.name ?: it }.ifBlank { "（空）" }) else MathText(row.before)
                    row.edit?.let { edit ->
                        HorizontalDivider(); Text("待应用：旧值 ↑ → 新值 ↓", color = MaterialTheme.colorScheme.primary)
                        if(f.kind==ReviewKind.METHOD_ATTEMPT) MethodReviewText(s,edit.change.after) else if(f.kind==ReviewKind.METHODS) Text(edit.change.after.labels.joinToString("、") { MethodCatalog.resolve(s.knowledgePoints,it)?.name ?: it }) else MathText(row.after.orEmpty()); Text(edit.change.reason, style = MaterialTheme.typography.bodySmall)
                        if (f.locked && edit.change.after != f.value) Text("与人工确认内容冲突：请先明确解锁，再核对新值。", color = MaterialTheme.colorScheme.error)
                        TextButton({ vm.captureAction { vm.repo.change { Dialogues.discardEdit(it, id, f.id) } } }, enabled = current) { Text("丢弃这条提议") }
                    }
                    if (f.id in d.unresolved) Text("AI仍有歧义，需要继续核对", color = MaterialTheme.colorScheme.tertiary)
                    FlowRow {
                        TextButton({ verdict(f, ReviewState.CORRECT) }, enabled = current) { Text(if(row.edit == null) "这一项正确" else "认可新值") }
                        TextButton({ verdict(f, ReviewState.REJECTED) }, enabled = current && !f.locked) { Text("有误") }
                        TextButton({ verdict(f, ReviewState.UNSURE) }, enabled = current && !f.locked) { Text("还不确定") }
                        TextButton({ editing = f }, enabled = current && !f.locked) { Text("手动修改") }
                        if(f.locked) TextButton({ unlocking = f }, enabled = current) { Text("解锁重核") }
                    }
                }
            }
        } else if (tab == "对话") {
            if (turns.isEmpty()) block("empty-talk") { EmptyState("从一处不确定开始", "例如：只有第三个错因不对。AI会带着当前候选和前序反馈继续核对。") }
            items(turns, key = { it.id }, contentType = { it.role }) { turn -> SheetCard(if(turn.role == "user") "你的反馈" else "AI说明 · 提议未自动应用") { MathText(turn.text) } }
            raw?.let { message -> block("raw") { ExpandSection("原始响应 / 中断内容", message.status) { MathText(message.text, streaming = active?.status == TaskStatus.RUNNING) } } }
            if(d.edits.isNotEmpty()) block("pending-link") { Button({ tab = "核对项" }) { Text("查看 ${d.edits.size} 项变化并逐项确认") } }
        } else {
            if(history.isEmpty()) block("empty-history") { EmptyState("尚未应用修订", "对话与草稿不会改变长期评估。") }
            items(history, key = { "${it.first.id}:${it.second}" }, contentType = { "review-history" }) { (application, fieldId) ->
                val result = application.results[fieldId]
                SheetCard("${d.fields.find { it.id == fieldId }?.kind?.label()} · ${result?.label() ?: "旧记录，无写入明细"}") {
                    Text("候选 v${application.revision} · 当时选择：${(application.intent[fieldId] ?: application.decisions[fieldId])?.label()}", style = MaterialTheme.typography.labelMedium)
                    result?.let { Text(it.reason) }
                    application.changes.find { it.fieldId == fieldId }?.let { change ->
                        Text(if (application.origins[fieldId] == ReviewOrigin.USER_PROVIDED) "用户提供" else "核对记录")
                        ReviewValueText(s,change.before); if (change.before != change.after) { Text("↓"); ReviewValueText(s,change.after) }; Text(change.reason)
                    }
                }
            }
        }
    }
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
    editing?.let { f -> ReviewEditor(s, d, f, { editing = null }) { value -> vm.captureAction {
        vm.repo.change { Dialogues.edit(it, id, f.id, value) }; selection = selection + f.id; editing = null
    } } }
}

@Composable private fun ReviewEditor(s: Snapshot, d: ReviewDialogue, f: ReviewField, close: () -> Unit, save: (ReviewValue) -> Unit) {
    var v by remember(f.id) { mutableStateOf(d.edits.find { it.change.fieldId == f.id }?.change?.after ?: f.value) }
    var labels by remember(f.id) { mutableStateOf(v.labels.joinToString("\n")) }
    var picking by remember { mutableStateOf<Int?>(null) }
    AlertDialog(onDismissRequest = close, title = { Text("局部修改 · ${f.kind.label()}") }, text = {
        LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("保存为待应用的用户提供修订，不会立即改画像。", style = MaterialTheme.typography.bodySmall) }
            when(f.kind) {
                ReviewKind.TITLE, ReviewKind.TEXT, ReviewKind.WORK, ReviewKind.ANNOTATION -> item { Field(v.text, "修订内容", { v = v.copy(text = it) }, 4) }
                ReviewKind.KNOWLEDGE, ReviewKind.METHODS -> item { Field(labels, "每行一个知识点（最多20个）", { labels = it }, 4) }
                ReviewKind.METHOD_ATTEMPT -> {
                    items(v.performances.indices.toList(),key={ "method:$it" },contentType={ "method-correction" }) { i ->
                        val p=v.performances[i]
                        fun update(next:MethodPerformance) { v=v.copy(performances=v.performances.toMutableList().also {it[i]=next}) }
                        Column {
                            Text(s.knowledgePoints.find {it.id==p.methodId}?.name ?: p.methodId)
                            TextButton({picking=i}) {Text("纠正方法归属")}
                            Choices(MethodOutcome.entries.map {it.label()},p.outcome.label()) {label->update(p.copy(outcome=MethodOutcome.entries.first {it.label()==label}))}
                            Choices(Assistance.entries.map {it.label()},p.assistance.label()) {label->update(p.copy(assistance=Assistance.entries.first {it.label()==label}))}
                            Text(p.basis.label());Field(p.evidence,"原尝试依据",{update(p.copy(evidence=it))},3)
                        }
                    }
                }
                ReviewKind.SEGMENT -> {
                    val seg = requireNotNull(v.segment)
                    item { Field(seg.text, "片段原文", { v = v.copy(segment = seg.copy(text = it)) }, 3) }
                    item { Choices(MediaRole.entries.filter { it !in setOf(MediaRole.AUTO, MediaRole.MIXED) }.map { it.label() }, seg.role.label()) { label -> v = v.copy(segment = seg.copy(role = MediaRole.entries.first { it.label() == label })) } }
                    item { Choices(ImageAuthor.entries.map { it.label() }, seg.author.label()) { label -> v = v.copy(segment = seg.copy(author = ImageAuthor.entries.first { it.label() == label })) } }
                    item { ProblemChoice(d.targets.size, seg.problemIndex) { v = v.copy(segment = seg.copy(problemIndex = it)) } }
                    item { Field(seg.attribution, "归属依据（例如：我确认是老师的订正）", { v = v.copy(segment = seg.copy(attribution = it)) }, 2) }
                }
                ReviewKind.ERROR -> {
                    val error = requireNotNull(v.error)
                    item { Field(error.knowledge, "针对哪个知识", { v = v.copy(error = error.copy(knowledge = it)) }) }
                    item { Choices(ErrorCategory.entries.map { it.label() }, error.category.label()) { label -> v = v.copy(error = error.copy(category = ErrorCategory.entries.first { it.label() == label })) } }
                    item { Field(error.quote, "逐字原文引用", { v = v.copy(error = error.copy(quote = it)) }, 3) }
                    item { Field(error.explanation, "错因解释 / 修订依据", { v = v.copy(error = error.copy(explanation = it)) }, 3) }
                    item { Choices(QuoteSource.entries.map { it.label() }, error.source.label()) { label -> v = v.copy(error = error.copy(source = QuoteSource.entries.first { it.label() == label })) } }
                    item { ProblemChoice(d.targets.size, error.problemIndex) { v = v.copy(error = error.copy(problemIndex = it)) } }
                    items(d.fields.filter { it.kind == ReviewKind.SEGMENT }, key = { it.id }) { sf -> val seg = sf.value.segment!!
                        Row { Checkbox(seg.id in error.segmentIds, { chosen -> v = v.copy(error = error.copy(segmentIds = if(chosen) error.segmentIds + seg.id else error.segmentIds - seg.id)) }); Text("${seg.problemIndex?.plus(1)?.let { "本页第${it}处" } ?: "待定"}：${seg.text.take(60)}") }
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ save(if(f.kind in setOf(ReviewKind.KNOWLEDGE,ReviewKind.METHODS)) v.copy(labels = labels.lines().map { it.trim() }.filter { it.isNotBlank() }) else v) }) { Text("保存待应用修订") } },
        dismissButton = { TextButton(close) { Text("取消") } })
    if(picking!=null) NodePicker(s,"纠正为明确方法",setOf(KnowledgeType.METHOD),{picking=null}) {p->
        val index=requireNotNull(picking);v=v.copy(performances=v.performances.toMutableList().also {it[index]=it[index].copy(methodId=p.id)});picking=null
    }
}
@Composable private fun ReviewValueText(s:Snapshot,value:ReviewValue) {
    if(value.performances.isNotEmpty()) MethodReviewText(s,value)
    else if(value.labels.isNotEmpty()) Text(value.labels.joinToString("、") { MethodCatalog.resolve(s.knowledgePoints,it)?.name ?: it })
    else MathText(value.readable())
}
@Composable private fun MethodReviewText(s:Snapshot,value:ReviewValue) {
    value.performances.forEach { p->Text("${s.knowledgePoints.find {it.id==p.methodId}?.name} · ${p.outcome.label()} · ${p.assistance.label()}");Text(p.evidence);Text(p.basis.label(),style=MaterialTheme.typography.bodySmall) }
}
@Composable private fun ProblemChoice(count: Int, selected: Int?, change: (Int?) -> Unit) {
    val labels = listOf("归属待定") + (1..count).map { "本页第${it}处" }
    Choices(labels, selected?.let { "本页第${it+1}处" } ?: "归属待定") { label -> change(labels.indexOf(label).takeIf { it > 0 }?.minus(1)) }
}
private fun QuoteSource.label() = when(this) { QuoteSource.STUDENT_WORK -> "文字作答"; QuoteSource.STUDENT_REPORT -> "学生自述"; QuoteSource.TEACHER_ANNOTATION -> "教师批注"; QuoteSource.EXTRACTED_WORK -> "图片学生片段" }
