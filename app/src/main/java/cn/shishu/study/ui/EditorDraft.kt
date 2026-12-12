package cn.shishu.study.ui

import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import cn.shishu.core.Address

internal data class DraftWrite(val owner: EditorDraft, val serial: Long, val before: String, val text: String)

internal class EditorDraft(val label: String, initial: String, val limit: Int) {
    var value by mutableStateOf(TextFieldValue(initial)); private set
    var committed by mutableStateOf(initial); private set
    var stored = initial; private set
    var serial by mutableLongStateOf(0); private set
    var inputEpoch by mutableIntStateOf(0); private set
    private var settled by mutableLongStateOf(0L)
    private var issued by mutableLongStateOf(0L)
    private var connection: Any? = null
    var interrupted by mutableStateOf(false); private set
    var endingComposition by mutableStateOf(false); private set
    var conflict by mutableStateOf<String?>(null); private set
    var notice by mutableStateOf(""); private set
    var sending by mutableStateOf(false); private set
    private var activeSend: DraftWrite? = null
    val ready get() = value.composition == null && !endingComposition && !interrupted && conflict == null
    val writing get() = settled < issued
    val saved get() = ready && !writing

    fun attach(token: Any) { connection?.takeUnless { it === token }?.let(::blur); connection = token }
    fun blur(token: Any) {
        if (connection === token && (value.composition != null || endingComposition)) {
            interrupted = value.text != committed
            endingComposition = false
            value = value.copy(composition = null)
        }
    }
    fun detach(token: Any) {
        if (connection === token) { blur(token); connection = null }
    }
    private fun selection(text: String, range: TextRange): TextRange {
        fun boundary(offset: Int): Int {
            val at = offset.coerceIn(0, text.length)
            return if (at in 1 until text.length && text[at].isLowSurrogate() && text[at - 1].isHighSurrogate()) at - 1 else at
        }
        return TextRange(boundary(range.start), boundary(range.end))
    }
    private fun valid(text: String): Boolean {
        if (text.length > limit) { notice = "最多 $limit 个 UTF-16 单元，本次输入未接纳；原文未截断。"; return false }
        if (text.indices.any { at -> when {
                text[at].isHighSurrogate() -> text.getOrNull(at + 1)?.isLowSurrogate() != true
                text[at].isLowSurrogate() -> text.getOrNull(at - 1)?.isHighSurrogate() != true
                else -> false
            } }) { notice = "字符不完整，本次输入未接纳；请重新选择或粘贴。"; return false }
        return true
    }
    fun input(token: Any, next: TextFieldValue, write: (DraftWrite) -> Unit) {
        if (connection !== token) return
        val changed = next.text != value.text
        if (changed && !valid(next.text)) return
        val ending = next.composition == null && next.text != committed && (value.composition != null || endingComposition)
        endingComposition = ending
        value = next.copy(selection = selection(next.text, next.selection))
        if (changed) { interrupted = false; notice = "" }
        if (!ending && next.composition == null && !interrupted && next.text != committed) publish(next.text, write)
    }
    fun settleComposition(token: Any, write: (DraftWrite) -> Unit) {
        if (connection !== token || !endingComposition) return
        endingComposition = false; notice = ""
        if (value.text != committed) publish(value.text, write)
    }
    private fun publish(text: String, write: (DraftWrite) -> Unit) {
        val before = committed
        committed = text
        serial++
        if (conflict == null) { issued = serial; write(DraftWrite(this, serial, before, text)) }
    }
    fun pending(edit: DraftWrite) = edit.owner === this && edit.serial in (settled + 1)..issued
    fun acknowledge(edit: DraftWrite) {
        if (!pending(edit)) return
        stored = edit.text; settled = edit.serial
    }
    fun failed(edit: DraftWrite, external: String) {
        if (!pending(edit)) return
        settled = edit.serial; conflict = external
    }
    fun observe(external: String) {
        if (sending) return
        if ((settled == serial && external != stored) || conflict != null) conflict = external
    }
    fun resolveExternal(keep: Boolean, write: (DraftWrite) -> Unit) {
        val external = conflict ?: return
        if (writing || !canMove() || interrupted) return
        stored = external; conflict = null; settled = serial
        if (keep && external != value.text) {
            committed = external; publish(value.text, write)
        } else replace(external)
    }
    fun resolveInterrupted(keep: Boolean, write: (DraftWrite) -> Unit) {
        if (!interrupted) return
        interrupted = false
        if (!keep) value = TextFieldValue(committed, selection(committed, value.selection))
        else if (value.text != committed) publish(value.text, write)
    }
    fun canMove(): Boolean {
        if (value.composition == null && !endingComposition) return true
        notice = "请先在输入法选定或取消候选，再切换位置。"; return false
    }
    fun locate(end: Boolean) {
        if (canMove()) value = value.copy(selection = TextRange(if (end) value.text.length else 0))
    }
    suspend fun revealEnd(end: Boolean) {
        if (!canMove()) return
        val offset = if (end) value.text.length else 0
        if (value.text.isNotEmpty() && value.selection == TextRange(offset)) {
            val token = connection
            val adjacent = value.copy(selection = TextRange(value.text.offsetByCodePoints(offset, if (end) -1 else 1)))
            value = adjacent
            withFrameNanos { }; withFrameNanos { }
            if (value !== adjacent || connection !== token) return
        }
        locate(end)
    }
    fun beginSend(expected: Long): DraftWrite? {
        if (expected != serial || sending || !ready) return null
        sending = true
        return DraftWrite(this, serial, committed, committed).also { activeSend = it }
    }
    fun endSend(ticket: DraftWrite, success: Boolean) {
        if (activeSend !== ticket) return
        activeSend = null; sending = false
        if (success) {
            stored = ""
            if (serial == ticket.serial && ready && committed == value.text) replace("")
            else if (serial == ticket.serial && value.text != committed) committed = ""
        }
    }
    private fun replace(text: String) {
        connection = null; inputEpoch++
        value = TextFieldValue(text, selection(text, value.selection)); committed = text
        stored = text; serial++; settled = serial; interrupted = false; notice = ""
    }
}

internal class EditorGroup {
    private val fields = mutableMapOf<String, EditorDraft>()
    var expanded by mutableStateOf<EditorDraft?>(null); private set
    var focused: EditorDraft? = null
    var resumeFocus = false; private set
    val ready get() = fields.values.all { it.ready }
    val saved get() = fields.values.all { it.saved }
    fun field(id: String, label: String, initial: String, limit: Int) = fields.getOrPut(id) { EditorDraft(label, initial, limit) }
    fun forget(id: String) { fields.remove(id) }
    fun expand(field: EditorDraft) { if (focused?.canMove() != false && field.canMove()) { resumeFocus = focused === field; expanded = field } }
    fun collapse() { if (expanded?.canMove() != false) expanded = null }
    fun allowSavedDeparture(): Boolean {
        val pending = fields.values.firstOrNull { !it.saved } ?: return true
        if (!pending.writing) expand(pending)
        return false
    }
}

internal open class EditorForm {
    val group = EditorGroup()
    var saving by mutableStateOf(false)
}

internal class EditorPage {
    val group = EditorGroup()
    var form by mutableStateOf<EditorForm?>(null)
}

internal class EditorPages : AutoCloseable {
    private val pages = mutableMapOf<List<Address>, EditorPage>()
    fun at(path: List<Address>) = pages.getOrPut(path) { EditorPage() }
    fun retain(path: List<Address>) { pages.keys.removeAll { it.size > path.size || it != path.take(it.size) } }
    override fun close() { pages.clear() }
}

internal val LocalEditorPage = staticCompositionLocalOf<EditorPage> { error("缺少页面编辑会话") }
