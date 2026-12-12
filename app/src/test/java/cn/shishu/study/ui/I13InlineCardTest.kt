@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.PlaceholderVerticalAlign
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test

class I13InlineCardTest {
    @Test fun missingOrClippedPlacementAndDrawFailureDowngradeOnlyTheAffectedFormula() = readerTest {
        val item = Item(text = """首\(a\)和\(\frac{1}{2}\)，再\(c\)及\(d\)末""")
        val page = ReadingList().apply { ItemBodyReader(item) }
        show(page); until { formulas == 4 }
        val part = blocks.single()
        val font = part.environment.font
        val runs = part.block.runs.filter { it.layout != null }
        val rects = runs.map { run ->
            val layout = requireNotNull(run.layout)
            val box = layout.inlineBox(font)
            assertEquals(PlaceholderVerticalAlign.TextCenter, box.placeholderVerticalAlign)
            Rect(0f, 0f, box.width.value * font, box.height.value * font)
        }
        part.block.checkPlaceholders(rects) { fail("normal placeholder rejected") }
        val initial = shelf.retainedBytes
        part.block.checkPlaceholders(listOf(rects[0], null, Rect(0f, 0f, rects[2].width, 1f), rects[3]), part.reject)
        until { formulas == 2 }
        assertEquals(listOf(runs.first(), runs.last()), blocks.single().block.runs.filter { it.layout != null })
        assertTrue(shelf.retainedBytes in 1 until initial)
        runs.first().drawOrReject(part.reject) { error("synthetic canvas failure") }
        until { formulas == 1 }
        show(); part.reject(runs.last().offset); show(page)
        assertEquals(1, platform.calls); assertEquals(1, formulas); assertEquals(item.text, visibleText)
        val annotated = requireNotNull(root.labeled(item.text)).actions()[SemanticsProperties.Text].single()
        val remaining = annotated.getStringAnnotations(0, annotated.length).single()
        assertEquals(runs.last().original, annotated.text.substring(remaining.start, remaining.end))
        assertTrue(blocks.single().frame().marks() > 100)
    }

    @Test fun trigonometryIntervalsAndSubscriptsStayInlineAroundAnInvalidFormula() = readerTest {
        val function = """\(f(x)=\sin\left(\omega x+\varphi\right)\)"""
        val interval = """\(\varphi\in\left[-\frac{\pi}{2},\frac{\pi}{2}\right)\)"""
        val invalid = """\(\unknown{a}\)"""
        val endpoints = """\(x_1,x_2\in\Bigl(0,\dfrac{3\pi}{2}\Bigr]\)"""
        val item = Item(text = "一、已知$function，$interval。\n二、核对$invalid。\n三、求满足$endpoints 的点。")
        show(ReadingList().apply { ItemBodyReader(item) }); until { formulas > 0 }
        val part = blocks.single()
        assertFalse(part.block.display)
        val annotated = requireNotNull(root.labeled(item.text)).actions()[SemanticsProperties.Text].single()
        assertEquals(listOf(function, interval, endpoints), annotated.getStringAnnotations(0, annotated.length)
            .map { annotated.text.substring(it.start, it.end) })
        assertTrue(part.block.runs.any { it.layout == null && invalid in it.original })
        val layouts = part.block.runs.mapNotNull { it.layout }
        assertEquals(listOf("sin", "ω", "φ"), layouts.first().operations.filterIsInstance<DrawOp.Glyph>()
            .map { it.text }.filter { it in listOf("sin", "ω", "φ") })
        val fraction = layouts[1].operations.filterIsInstance<DrawOp.Glyph>()
        assertEquals(2, fraction.count { it.text == "π" && it.baseline < layouts[1].baseline })
        assertEquals(2, fraction.count { it.text == "2" && it.baseline > layouts[1].baseline })
        val points = layouts.last().operations.filterIsInstance<DrawOp.Glyph>()
        assertTrue(points[1].baseline > points[0].baseline && points[4].baseline > points[3].baseline)
        val frame = part.frame()
        assertTrue(frame.baselines.size >= 3 && frame.marks(frame.baselines.last() - 10) > 0)
        assertEquals(item.text, visibleText)
    }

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
