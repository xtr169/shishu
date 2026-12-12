package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class I12LongReaderTest {
    private fun frame(doc: LongReader, page: Int = 0) = ReaderFrame(doc, page, 640, 32f, 0x121212)

    @Test fun plainPagesRoundTripChineseBlankLinesEscapesCrLfAndSurrogates() {
        val source = "首行" + "中".repeat(2397) + "🌿" + ("\r\n\r\n保留 \\$ 与 \\\\( 非公式。\n".repeat(240)) + "末行"
        val doc = LongReader.index(source)
        assertFalse(doc.hasMath)
        assertTrue(doc.pages.size > 2)
        assertEquals(source, doc.pages.joinToString("") { source.substring(it.start, it.end) })
        doc.pages.forEach {
            assertTrue(it.end - it.start in 1..2400)
            assertFalse(source[it.start].isLowSurrogate())
            assertFalse(it.start > 0 && source[it.start] == '\n' && source[it.start - 1] == '\r')
        }
        assertEquals(source, (0 until doc.rawCount).joinToString("") { OutputPolicy.page(source, it) })
        assertEquals(0, doc.rawAt(2400)); assertEquals(2401, doc.rawStart(1))
    }

    @Test fun hundredLineMixedPageOpensInFormatWithoutRawOrAnotherPage() {
        val text = "首行\n" + "取有限点验证符号\n".repeat(100) + "\\(a<b\\)\n末行"
        val doc = LongReader.index(text)
        val position = ReaderPosition().open()
        assertEquals(1, position.count(doc)); assertTrue(position.full); assertFalse(position.raw)
        val html = ReaderHtml.document(frame(doc, position.page(doc)), 1, 0)
        assertTrue(html.contains("首行\n")); assertTrue(html.contains("a&lt;b")); assertTrue(html.contains("\n末行"))
        assertEquals(1, doc.formulas(doc.pages.single()).size)
    }

    @Test fun formulaCrossingRawBoundaryMovesOnceAndFormatsAsOneExpression() {
        val expression = "\\[" + "a+".repeat(1600) + "R_{987}\\]"
        val text = "甲".repeat(2395) + expression + "\n跨页末行"
        val doc = LongReader.index(text)
        val position = ReaderPosition().open().go(doc, 1)
        assertEquals(3, doc.pages.size); assertEquals(2395, position.offset)
        val formula = doc.pages.flatMap(doc::formulas).single()
        assertNull(formula.problem); assertEquals(expression, text.substring(formula.start, formula.end))
        val raw = position.copy(raw = true).go(doc, 1)
        assertEquals(1, raw.copy(raw = false).page(doc)); assertEquals(2, position.go(doc, 2).page(doc))
    }

    @Test fun allFourFencesAndThirtyTwoFormulaBudgetKeepBoundedContiguousPages() {
        val text = "\\(a\\)\\[b\\]" + "$$" + "c" + "$$" + "\u0024d\u0024" + "\\(e\\)".repeat(64)
        val doc = LongReader.index(text)
        val groups = doc.pages.map(doc::formulas)
        assertEquals(listOf(32, 32, 4), groups.map { it.size })
        assertEquals(MathFence.entries, groups.first().take(4).map { it.fence })
        assertTrue(groups.flatten().all { it.problem == null })
        assertEquals(text.length, doc.pages.sumOf { it.end - it.start })
    }

    @Test fun oversizedAndUnclosedFormulaLeaveTheirRawRangesAndFollowingMathReachable() {
        val giant = "k".repeat(100_000)
        val doc = LongReader.index("首行\\[$giant\\]\\(缺闭符\r\n \r\n\\(x+1\\)\n末行<script>bad()</script>")
        val formulas = doc.pages.flatMap(doc::formulas)
        assertEquals(listOf(FormulaProblem.LENGTH, FormulaProblem.OPEN, null), formulas.map { it.problem })
        val warning = ReaderHtml.document(frame(doc, 1), 2, 0)
        assertTrue(warning.length < 3000); assertTrue(warning.contains("原文第 1–42 页")); assertFalse(warning.contains(giant))
        val last = ReaderHtml.document(frame(doc, doc.pages.lastIndex), 3, 0)
        assertTrue(last.contains("x+1")); assertTrue(last.contains("末行&lt;script&gt;")); assertFalse(last.contains("<script>bad()"))
    }

    @Test fun reconfigurationAndReleaseRejectStaleWebViewCallbacks() {
        val frame = frame(LongReader.index("\\(x\\)"))
        val gate = ReaderGeneration()
        val first = gate.bind(frame)!!; assertNull(gate.bind(frame))
        val wide = gate.bind(frame.copy(widthPx = 1440))!!
        val big = gate.bind(frame.copy(widthPx = 1440, fontPx = 72f))!!
        assertFalse(gate.accepts(first)); assertFalse(gate.accepts(wide)); assertTrue(gate.accepts(big))
        gate.release(); assertFalse(gate.accepts(big)); assertNull(gate.bind(frame))
    }

    @Test fun streamingClosureResumesBySourceOffsetEvenWhenPageBreakMoves() {
        val prefix = "中".repeat(2360) + "\\[x+"
        val partial = LongReader.index(prefix, true)
        assertEquals(FormulaProblem.RECEIVING, partial.formulas(partial.pages.single()).single().problem)
        val atExpression = ReaderPosition(offset = 2360).open()
        val final = LongReader.index(prefix + "a+".repeat(100) + "1\\]\n终态末行")
        assertEquals(0, atExpression.page(partial)); assertEquals(1, atExpression.page(final))
        assertNull(final.formulas(final.pages[1]).single().problem); assertEquals(prefix, partial.text)
    }
}
