@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.ui.semantics.SemanticsProperties
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test

class I13InlineCardTest {
    @Test fun threeQuestionsInlineFromZeroWidthAndBlankOrFailedPainterFallback() = readerTest {
        val item = Item(text = "一、已知\\(x_1=\\frac{1}{\\sqrt2}\\)。\n二、求\\(x^2\\)。\n三、证明。")
        fun card() = ReadingList().apply { ItemBodyReader(item) }
        platform.width = 0; show(card()); assertEquals(0, platform.calls); assertEquals(item.text, visibleText)
        platform.width = 330; until { formulas == 2 }
        val annotated = requireNotNull(root.labeled(item.text)).actions()[SemanticsProperties.Text].single()
        assertEquals(listOf("\\(x_1=\\frac{1}{\\sqrt2}\\)", "\\(x^2\\)"),
            annotated.getStringAnnotations(0, annotated.length).map { annotated.text.substring(it.start, it.end) })
        val frame = blocks.single().frame(); assertTrue(frame.marks() > 100 && frame.baselines.size == 3)
        assertTrue(frame.marks(frame.baselines.last() - 10) > 0)
        for (fail in listOf(false, true)) {
            platform.empty = !fail; platform.fail = fail; shelf.close(); shelf = ReaderShelf()
            show(card()); until { platform.calls >= if (fail) 3 else 2 }
            assertEquals(1, shelf.retainedCount); assertEquals(if (fail) 3 else 2, platform.calls)
            assertEquals(item.text, visibleText); assertEquals(0, formulas); assertNotNull(root.labeled(item.text))
            assertTrue(blocks.single().frame().marks() > 0)
        }
    }
    @Test fun closedAnswerDoesNotIndexAndMissingResultDoesNotBlockBodyOrRetryOnReturn() = readerTest {
        val item = Item(text = "题干\\(x\\)末行", generated = true, answer = "答案\\(y\\)")
        platform.blocker = CompletableDeferred()
        var accessed = false
        val page = ReadingList().apply {
            ItemBodyReader(item)
            gate("answer", "参考答案") {
                accessed = true
                card("solution", "参考答案") { body(item.answer, readerSource("item", item.id, "answer")) }
            }
        }
        show(page); until { platform.calls == 1 }
        assertFalse(accessed); assertEquals(item.text, visibleText); assertTrue(blocks.single().frame().marks() > 20)
        val doc = InlineDocument(item.text)
        val key = ReaderKey.of(readerSource("item", item.id, "body"), doc, doc.row(0), blocks.single().environment)
        until { shelf.peek(key)?.isEmpty() == true }
        show(); show(page); assertEquals(1, platform.calls); assertEquals(item.text, visibleText); assertFalse(accessed)
    }
    @Test fun narrowLargeReplyScrollsToFinalLineAndNextMessageWithLocalWideInk() = readerTest {
        platform.width = 187; scale = 1.75f
        val formula = "\\[\\alpha+" + "x_{12}+".repeat(45) + "\\boxed{\\Omega}\\]"
        val first = Message(role = "assistant", task = TaskKind.HINT, text = "开头\n" + "代入检验。\r\n".repeat(101) + formula + "\n终点乙")
        val next = first.copy(id = newId(), text = "下一条丙")
        val list = ReadingList().apply { for (row in listOf(first, next)) ChatMessageCard(row, null, false, { error("unexpected") }) {} }
        assertEquals(1, traverse(list, listOf("终点乙", "下一条丙")))
        show(reply(first)); until { formulas == 1 && blocks.any { it.block.display && it.lease != null } }
        assertEquals(1.75f, blocks.first().environment.scale)
        val wide = blocks.single { it.block.display }; val start = wide.frame(); horizontal(50000f); val end = wide.frame()
        assertTrue(start.marks() > 0 && end.marks() > 0); assertFalse(start.pixels.contentEquals(end.pixels))
        assertTrue(visibleText.endsWith("终点乙"))
    }
}
