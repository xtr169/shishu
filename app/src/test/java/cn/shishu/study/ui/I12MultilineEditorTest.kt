package cn.shishu.study.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import cn.shishu.core.Address
import cn.shishu.core.Place
import org.junit.Assert.*
import org.junit.Test

class I12MultilineEditorTest {
    @Test fun fourteenLineWorkChangesOnlyTheLastSign() {
        val source = (1..14).joinToString("\n") { "第${it}行 = +" }
        val group = EditorGroup(); val field = group.field("work", "过程", source, 60000)
        val token = Any(); field.attach(token)
        val writes = mutableListOf<DraftWrite>()
        group.expand(field); field.locate(true)
        field.input(token, field.value.copy(selection = TextRange(source.length, source.length - 1)), writes::add)
        assertTrue(writes.isEmpty()); assertEquals(source.length, field.value.selection.start)
        val edited = source.dropLast(1) + "−"
        field.input(token, TextFieldValue(edited, TextRange(edited.length)), writes::add)
        field.acknowledge(writes.single()); group.collapse(); field.locate(false)
        assertEquals(edited, field.value.text); assertEquals(source.lines().first(), field.stored.lines().first())
        assertEquals(TextRange.Zero, field.value.selection); assertNull(group.expanded)
    }

    @Test fun equalTextNeverSharesSelectionAcrossPageFieldOrOperation() {
        val pages = EditorPages(); val first = listOf(Address(Place.CAPTURE, "one")); val second = first + Address(Place.CAPTURE, "two")
        val page = pages.at(first); val field = page.group.field("work", "过程", "a😀b", 100)
        val token = Any(); field.attach(token)
        field.input(token, field.value.copy(selection = TextRange(4, 2))) { fail("selection wrote") }
        page.group.expand(field); field.detach(token)
        assertEquals(TextRange(4, 1), pages.at(first).group.expanded!!.value.selection)
        assertEquals(TextRange.Zero, page.group.field("annotation", "批注", field.value.text, 100).value.selection)
        val other = pages.at(second).group.field("work", "过程", field.value.text, 100)
        assertEquals(TextRange.Zero, other.value.selection)
        val form = EditorForm(); page.form = form; val local = form.group.field("text", "修订", field.value.text, 100)
        local.locate(true); page.form = EditorForm()
        assertEquals(TextRange.Zero, page.form!!.group.field("text", "修订", field.value.text, 100).value.selection)
        pages.retain(first); assertNotSame(other, pages.at(second).group.field("work", "过程", "", 100))
        assertSame(field, pages.at(first).group.expanded)
        pages.close(); assertNotSame(page, pages.at(first)); assertNull(pages.at(first).group.expanded)
    }

    @Test fun composingAndInterruptedConnectionsDoNotPublishProvisionalCharacters() {
        val group = EditorGroup(); val field = group.field("feedback", "反馈", "题", 6000)
        val token = Any(); field.attach(token); val writes = mutableListOf<DraftWrite>()
        field.input(token, TextFieldValue("题jie", TextRange(4), TextRange(1, 4)), writes::add)
        group.expand(field); assertNull(group.expanded); assertEquals("题jie", field.value.text)
        field.input(token, TextFieldValue("题"), writes::add); assertTrue(writes.isEmpty())
        field.input(token, TextFieldValue("题解", TextRange(2), TextRange(1, 2)), writes::add)
        field.input(token, field.value.copy(composition = null), writes::add); assertTrue(writes.isEmpty())
        field.settleComposition(token, writes::add); assertEquals("题解", writes.single().text)
        field.input(token, TextFieldValue("题解da", TextRange(4), TextRange(2, 4)), writes::add)
        field.input(token, field.value.copy(composition = null), writes::add); field.blur(token)
        field.settleComposition(token, writes::add); field.input(token, field.value, writes::add); field.detach(token)
        val rebuilt = Any(); field.attach(rebuilt); field.input(token, TextFieldValue("旧输入连接"), writes::add)
        field.input(rebuilt, field.value.copy(selection = TextRange.Zero), writes::add)
        assertNull(field.value.composition); assertTrue(field.interrupted); assertEquals("题解da", field.value.text)
        field.resolveInterrupted(false, writes::add); assertEquals("题解", field.value.text); assertEquals(1, writes.size)
    }

    @Test fun overBudgetMiddlePasteAndHalfSurrogateLeaveTailAndSelectionUntouched() {
        val field = EditorDraft("反馈", "首😀末", 6); val token = Any(); field.attach(token); field.locate(true)
        val before = field.value
        for (invalid in listOf("首🚀😀🚀末", "首\uD83D末")) {
            field.input(token, TextFieldValue(invalid)) { fail("rejected paste wrote") }; assertEquals(before, field.value)
            assertTrue(field.notice.isNotBlank())
        }
        field.input(token, TextFieldValue("首🚀😀末"), field::acknowledge); assertEquals("首🚀😀末", field.stored)
    }

    @Test fun oldAcknowledgementsNeverResetTextAndExternalReplacementRequiresAChoice() {
        val field = EditorDraft("原文", "首末", 100); val token = Any(); field.attach(token); val writes = mutableListOf<DraftWrite>()
        for (text in listOf("首一末", "首二末")) field.input(token, TextFieldValue(text, TextRange(2)), writes::add)
        field.acknowledge(writes.first()); field.observe("首一末"); assertNull(field.conflict)
        field.acknowledge(writes.last()); field.acknowledge(writes.first()); assertEquals("首二末", field.stored)
        field.observe("外部新稿"); assertEquals("首二末", field.value.text); assertEquals(TextRange(2), field.value.selection)
        field.resolveExternal(true, writes::add); assertEquals("外部新稿", writes.last().before); field.acknowledge(writes.last())
        field.observe("短"); field.resolveExternal(false, writes::add); assertEquals("短", field.value.text)
        assertEquals(TextRange(1), field.value.selection); assertEquals(3, writes.size)
    }

    @Test fun sendingTakesOneRevisionNotTheNextSevenLineRequest() {
        val source = (1..7).joinToString("\n") { "问题$it" }; val field = EditorDraft("本次请求", source, 6000)
        val token = Any(); field.attach(token); val first = field.beginSend(field.serial)!!
        assertNull(field.beginSend(first.serial)); field.input(token, TextFieldValue("$source\n续问"), field::acknowledge)
        field.endSend(first, true); assertEquals("$source\n续问", field.value.text); assertNull(field.beginSend(first.serial))
        val second = field.beginSend(field.serial)!!; field.endSend(first, true); assertTrue(field.sending)
        field.endSend(second, true); assertEquals("", field.value.text); assertNull(field.beginSend(second.serial))
    }

    @Test fun conflictWaitsForQueuedWritesAndReloadRevokesTheirReceipts() {
        val group = EditorGroup(); val token = Any(); val field = group.field("feedback", "反馈", "原", 6000)
        val writes = mutableListOf<DraftWrite>(); field.attach(token)
        for (text in listOf("甲", "乙")) field.input(token, TextFieldValue(text), writes::add)
        field.failed(writes.first(), "外部原稿"); field.resolveExternal(false, writes::add)
        assertTrue(field.writing); assertFalse(group.allowSavedDeparture()); assertNull(group.expanded)
        assertEquals("乙", field.value.text); assertEquals("外部原稿", field.conflict)
        field.input(token, TextFieldValue("尚未落库的丙"), writes::add); assertEquals(2, writes.size)
        field.failed(writes.last(), "外部原稿"); assertFalse(group.allowSavedDeparture()); assertSame(field, group.expanded)
        field.resolveExternal(false, writes::add); assertTrue(group.allowSavedDeparture())
        assertTrue(field.saved); assertEquals("外部原稿", field.value.text); assertFalse(field.pending(writes.last()))
        field.acknowledge(writes.last()); assertEquals("外部原稿", field.stored)
    }
}
