package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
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

private class ReceiptForm(val receiptId: String, val targetId: String, val mode: String, val fieldId: String,
    val revision: Long, val initial: String, initialNumber: String, initialRole: MediaRole, initialDestination: String) : EditorForm() {
    val operation = newId()
    var number by mutableStateOf(initialNumber)
    var role by mutableStateOf(initialRole)
    var destination by mutableStateOf(initialDestination)
    var replaceLock by mutableStateOf(false)
}

@Composable internal fun IntakeRevisionScreen(vm: StudyViewModel, snapshot: Snapshot, itemId: String, open: (String) -> Unit) {
    val receipt = IntakeRevisions.forItem(snapshot, itemId) ?: run { EmptyState("这次收录已改变", "可从原页查看历史回执。"); return }
    val dialogue = snapshot.dialogues.single { it.sourceTaskId == receipt.taskId && it.itemId == receipt.sourceId }
    val go = LocalStudyOpen.current
    val choices = receipt.targets.filter { it.mergedInto == null && it.body != BodyState.SKIPPED }
    var focus by rememberSaveable(receipt.id) { mutableStateOf(itemId) }
    val target = choices.find { it.itemId == focus } ?: choices.firstOrNull()
    val item = target?.let { binding -> snapshot.items.find { it.id == binding.itemId } }
    val writable = backgroundValue(false, snapshot, receipt.id) { IntakeRevisions.writable(snapshot, receipt, dialogue) }
    val page = LocalEditorPage.current
    var lastEdit by rememberSaveable(receipt.id) { mutableStateOf("") }
    fun begin(mode: String, field: ReviewField? = null, fieldId: String = field?.id.orEmpty()) {
        if (target == null) return
        val segment = field?.value?.segment
        page.form = ReceiptForm(receipt.id, target.itemId, mode, fieldId, dialogue.revision, segment?.text ?: field?.value?.text.orEmpty(),
            if (mode == "题号") target.printedNumber.orEmpty() else "", segment?.role ?: MediaRole.UNKNOWN,
            when { mode == "合题" -> ""; segment?.problemIndex != null -> receipt.targets[segment.problemIndex!!].itemId; else -> target.itemId })
    }
    val visibleFields = dialogue.fields.filter { field -> field.kind == ReviewKind.SEGMENT && (field.problemIndex() == target?.position || field.problemIndex() == null) }
    ReadingPage {
        block("scope") {
            Text("修订", style = MaterialTheme.typography.headlineSmall)
            Text("已收内容不需要逐项批准。对照原页，改有问题的一行即可。")
            TextButton({ go(Place.SOURCE, receipt.id) }) { Text("查看原始页") }
            if (!writable) Text("原收录的授权已停用或来源已变。仅查看已保存的内容和历史。")
            if (target != null) Choices(choices, target, { "${it.label}（位置 ${it.position + 1}）" }) { focus = it.itemId }
        }
        receipt.revisions.find { it.id == lastEdit }?.affected?.forEach { id ->
            val binding = receipt.targets.single { it.itemId == id }
            val saved = snapshot.items.find { it.id == id && !it.archived }
            if (saved != null) card("saved:$id", "已保存修订 · ${binding.label}") {
                if (target?.itemId != id) body(saved.text, readerSource("revision", receipt.id, id, "saved"))
                body("我的过程：${saved.work.ifEmpty { "无" }}", readerSource("revision", receipt.id, id, "work"))
                body("老师批注：${saved.annotation.ifEmpty { "无" }}", readerSource("revision", receipt.id, id, "annotation"))
                section { TextButton({ open(id) }) { Text("打开资料") } }
            }
        }
        if (target != null) card("body:${target.itemId}", target.label) {
            val field = IntakeBodies.text(dialogue, target.position)
            body(item?.text ?: field.value.text.ifBlank { "未辨明的正文" }, readerSource("revision", receipt.id, target.itemId, field.id))
            section {
                if (item != null) TextButton({ open(item.id) }) { Text("打开这份资料 →") }
                if (writable) {
                    TextButton({ begin("改正文", field) }) { Text("改正文") }
                    if (target.body == BodyState.SAVED && item != null) {
                        TextButton({ begin("题号") }) { Text("改印刷题号") }
                        ExpandSection("拆题或合题", "只改本页，保留原始去向") {
                            TextButton({ begin("拆题") }, enabled = choices.size < 12 && item.text.length > 1) { Text("把正文后半段拆成另一题") }
                            TextButton({ begin("合题") }, enabled = target.itemId != receipt.sourceId && choices.count { it.body == BodyState.SAVED } > 1) { Text("将这道并入本页另一题") }
                        }
                    }
                }
            }
        }
        visibleFields.forEach { field ->
            val segment = requireNotNull(field.value.segment)
            card("field:${field.id}", when { field.id in receipt.localSegments -> "原页局部 · 存疑"; field.origin == ReviewOrigin.USER_PROVIDED -> "人工修订"; segment.legible && segment.confidence == Confidence.PENDING -> "AI · 存疑"; else -> "原页片段" }) {
                section { Text("${segment.role.label()} · ${segment.author.label()} · ${segment.problemIndex?.let { receipt.targets[it].label } ?: "归属未明"}") }
                body(segment.text.ifBlank { "（字迹不清）" }, readerSource("revision", receipt.id, field.id, segment.author.name, segment.problemIndex?.toString()))
                if (writable) section { TextButton({ begin("改这一行", field) }) { Text("改这一行 · 内容、作者、归属") } }
            }
        }
        block("history") {
            receipt.targets.filter { it.mergedInto != null }.forEach { old -> Text("${old.label} → 已并入${receipt.targets.single { it.itemId == old.mergedInto }.label}") }
        }
            if (receipt.revisions.isNotEmpty()) gate("history:${receipt.id}", "修订记录", "共 ${receipt.revisions.size} 次，保留 AI 原值") {
                receipt.revisions.asReversed().forEach { row ->
                  card("revision:${row.id}", "${dateLabel(row.time)} · ${row.kind.label} · ${row.affected.joinToString("、") { id -> receipt.targets.single { it.itemId == id }.label }}") {
                    if (row.kind == IntakeEditKind.NUMBER) section { Text("题号：${row.previousNumber ?: "未知"} → ${row.number ?: "未知"}") }
                    dialogue.applications.singleOrNull { it.id == row.id }?.changes?.forEach { change ->
                        body(change.before.readable(), readerSource("revision", row.id, change.fieldId, "before"))
                        body("→ ${change.after.readable()}", readerSource("revision", row.id, change.fieldId, "after"))
                    }
                    if (writable && row.kind != IntakeEditKind.UNDO && receipt.revisions.none { newer -> newer.revision > row.revision && newer.affected.any { it in row.affected } })
                        section { TextButton({ begin("还原", fieldId = row.id) }) { Text("还原这次修订") } }
                  }
                }
            }
        block("dialogue") {
            TextButton({ go(Place.DIALOGUE, dialogue.id) }) { Text("查看逐项反馈与原回执") }
        }
    }
    val session = page.form as? ReceiptForm ?: return
    if (target == null || session.receiptId != receipt.id) return
    val form = session.mode; val fieldId = session.fieldId; val revision = session.revision; val operation = session.operation
    var number by session::number; var role by session::role; var destination by session::destination; var replaceLock by session::replaceLock
    val editor = if (form in listOf("改正文", "改这一行", "拆题")) session.group.bind("body",
        if (form == "拆题") "输入从哪里拆起：粘贴完整的第二道原文" else "忠实原文（保留原来的错式）", session.initial, if (form == "改这一行") 12000 else 60000) else null
    val value = editor?.draft?.committed.orEmpty()
    val valid = writable && target.itemId == session.targetId && dialogue.revision == revision
    fun submit(anchor: String, change: IntakeChange) {
        if (!valid || session.saving || page.form !== session) return
        val request = IntakeCorrection(receipt.id, revision, anchor, change, operation)
        session.saving = true
        vm.captureAction { try {
            val saved = vm.repo.correctIntake(request)
            lastEdit = saved.id
            if (saved.kind == IntakeEditKind.MERGE || saved.kind == IntakeEditKind.SPLIT) focus = saved.other ?: anchor
            if (page.form === session) page.form = null
        } finally { session.saving = false } }
    }
    val field = dialogue.fields.find { it.id == fieldId }; val segment = field?.value?.segment
    val destinations = choices.filter { it.body == BodyState.SAVED && (form != "合题" || it != target) }
    val selected = destinations.find { it.itemId == destination }
    val before = receipt.revisions.find { it.id == fieldId }
    val splitOffset = item?.text?.let { if (value.isNotBlank() && it.endsWith(value)) it.length - value.length else -1 } ?: -1
    val change = when (form) {
        "题号" -> IntakeChange.Number(number.ifBlank { null })
        "拆题" -> if (splitOffset > 0) IntakeChange.Split(splitOffset, number.ifBlank { null }) else null
        "合题" -> selected?.let { IntakeChange.Merge(it.itemId) }
        "还原" -> before?.let { IntakeChange.Undo(it.id) }
        "改正文" -> field?.let { IntakeChange.Field(it.id, ReviewValue(text = value), replaceLock) }
        else -> if (field == null || segment == null || selected == null || role == MediaRole.UNKNOWN) null else {
            val author = when (role) { MediaRole.WORK -> ImageAuthor.STUDENT; MediaRole.ANNOTATION -> ImageAuthor.TEACHER; else -> ImageAuthor.UNKNOWN }
            val attribution = if (role == segment.role && selected.position == segment.problemIndex && author == segment.author && segment.attribution.isNotBlank()) segment.attribution else "学生对照原页指定：${selected.label} · ${role.label()}"
            IntakeChange.Field(field.id, ReviewValue(segment = segment.copy(text = value, role = role, author = author, problemIndex = selected.position, attribution = attribution)), replaceLock)
        }
    }
    EditorFormDialog(session, listOfNotNull(editor), form, { page.form = null }, {
        TextButton({ if (change != null) submit(if (form == "还原") before!!.anchor else if (segment != null && segment.problemIndex == null) receipt.sourceId else target.itemId, change) },
            enabled = valid && !session.saving && session.group.ready && change != null && (field?.locked != true || replaceLock) && (form !in listOf("改正文", "改这一行") || value.isNotBlank())) { Text(if (form == "合题") "确认合题" else if (form == "还原") "确认还原" else "保存修订") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!valid) Text("原页、目标或修订版本已变化，不能覆盖。可复制草稿后取消。")
            if (editor != null) CompactEditor(editor, 3)
            if (form in listOf("拆题", "题号")) Field(number, "印刷题号，可留空", { number = it })
            if (form == "改这一行") Choices(listOf(MediaRole.WORK, MediaRole.ANNOTATION, MediaRole.QUESTION, MediaRole.NOTE), role,
                { if (it == MediaRole.WORK) "我的作答" else if (it == MediaRole.ANNOTATION) "老师批注" else it.label() }) { role = it }
            if (form in listOf("合题", "改这一行")) { Text("归属到哪道题？"); Choices(destinations.map { it.itemId }, destination,
                { id -> destinations.single { it.itemId == id }.let { "${it.label}（${it.position + 1}）" } }) { destination = it } }
            if (form == "合题") Text("原题保留去向；不把原题的学习表现算给另一题。")
            if (form == "还原") Text("追加逆向记录，不删除原来的修订；有更新或保护的资料不会被覆盖。")
            if (field?.locked == true) TextButton({ replaceLock = !replaceLock }) { Text(if (replaceLock) "已明确允许修改这一个锁定值" else "此项已锁定，点此明确修改这一项") }
        }
    }
}
