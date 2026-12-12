@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import org.junit.Assert.*
import org.junit.Test

class I13InlineCardTest {
    @Test fun threeQuestionsInlineFromZeroWidthAndBlankOrFailedPainterFallback() = readerTest {
        val item = Item(text = "一、已知\\(x_1=\\frac{1}{\\sqrt2}\\)。\n二、求\\(x^2\\)。\n三、证明。")
        fun card() = ReadingList().apply { ItemBodyReader(item) }
        platform.width = 0; show(card()); assertEquals(0, platform.calls); assertEquals(item.text, visibleText)
        platform.width = 330; until { formulas == 2 }; assertNotNull(root.labeled(item.text))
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
