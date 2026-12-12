package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class I12LongReaderTest {
    private fun roundTrip(doc: InlineDocument) {
        val rows = doc.rows()
        assertEquals(doc.text, rows.joinToString("") { doc.text.substring(it.start, it.end) })
        for (row in rows) {
            assertTrue(row.end - row.start <= doc.stride * 2 + MathParser.MAX_UNITS)
            assertFalse(doc.text.getOrNull(row.start)?.isLowSurrogate() == true)
            assertFalse(doc.text.getOrNull(row.start) == '\n' && doc.text.getOrNull(row.start - 1) == '\r')
        }
    }
    @Test fun plainRoundTripChineseBlankLinesEscapesCrLfAndSurrogates() {
        val doc = InlineDocument("中".repeat(319) + "🌿" + "\r\n\r\n保留 \\$ 与 \\\\( 非公式。\n".repeat(240) + "末行")
        roundTrip(doc); assertTrue(doc.tokens().isEmpty())
    }
    @Test fun hundredLinesKeepLastAndBlankLines() {
        val doc = InlineDocument("首行\n" + "取有限点验证符号\n".repeat(100) + "\\(a<b\\)\n末行\n\n")
        roundTrip(doc); assertEquals(1, doc.tokens().size)
        assertEquals(doc.text, doc.rows().joinToString("\n") { doc.blocks(it, 360, emptyMap()).single().original })
    }
    @Test fun crossingFormulaMovesOnceAndIsAtomic() {
        val expression = "\\[" + "a+".repeat(1600) + "R_{987}\\]"
        val doc = InlineDocument("甲".repeat(2395) + expression + "\n末行")
        roundTrip(doc); val token = doc.tokens().single()
        assertEquals(expression, doc.text.substring(token.start, token.end)); assertEquals(doc.at(2395), doc.at(4000))
        assertNull(token.problem)
    }
    @Test fun allFourFencesAndAdjacentUnlimited() {
        val doc = InlineDocument("\\(a\\)\\[b\\]" + "$$" + "c" + "$$" + "\u0024d\u0024" + "\\(e\\)".repeat(64))
        assertEquals(MathFence.entries, doc.tokens().take(4).map { it.fence }); assertEquals(68, doc.tokens().size)
        val adjacent = InlineDocument("\u0024x\u0024\u0024y\u0024\u0024\u0024z\u0024\u0024")
        assertEquals(listOf(MathFence.DOLLAR, MathFence.DOLLAR, MathFence.DOLLARS), adjacent.tokens().map { it.fence })
    }
    @Test fun oversizedAndUnclosedLeaveFollowingMathReachable() {
        val doc = InlineDocument("首行\\[" + "k".repeat(100000) + "\\]\\(缺闭符\r\n \r\n\\(x+1\\)\n末行")
        roundTrip(doc); assertEquals(listOf(FormulaProblem.LENGTH, FormulaProblem.OPEN, null), doc.tokens().map { it.problem })
    }
    @Test fun reconfigurationAndReleaseRejectStaleInk() {
        val doc = InlineDocument("\\(x\\)"); val shelf = ReaderShelf()
        val key = ReaderKey.of(ReaderSource.of("a"), doc, doc.row(0), reading)
        val first = shelf.bind(key)!!; first.release(); val next = shelf.bind(key.copy(environment = reading.copy(width = 900)))!!
        assertFalse(first.publish(emptyMap())); assertTrue(next.current); shelf.close(); assertFalse(next.current)
    }
    @Test fun streamingClosureResumesBySourceOffset() {
        val prefix = "中".repeat(2360) + "\\[x+"; val partial = InlineDocument(prefix, true)
        assertEquals(FormulaProblem.RECEIVING, partial.tokens().single().problem)
        val final = InlineDocument(prefix + "a+".repeat(100) + "1\\]\n终态末行")
        assertEquals(2360, final.row(final.at(2360)).formulas.single().start); assertNull(final.tokens().single().problem)
        assertEquals(FormulaProblem.OPEN, InlineDocument(prefix).tokens().single().problem)
    }
    @Test fun paragraphRecoveryDoesNotSplitPairedMultilineFormula() {
        val paired = "\\[\\begin{aligned}a&=1\\\\\r\n \r\nb&=2\\end{aligned}\\]"
        val doc = InlineDocument("首行\n$paired\n\\(缺闭符\r\n" + " ".repeat(2500) + "\r\n可达的正文\u0024z\u0024末行")
        assertEquals(listOf(paired, "\\(缺闭符", "\u0024z\u0024"), doc.tokens().map { doc.text.substring(it.start, it.end) }); roundTrip(doc)
    }
    @Test fun noPhantomEndOrSplitCrLf() {
        val first = "中".repeat(319) + "\r\n"; val doc = InlineDocument(first + "末行")
        assertEquals(first.length, doc.row(0).end); assertEquals(1, doc.at(321)); roundTrip(doc)
        assertEquals(first, InlineDocument(first).rows().filter { it.start < it.end }.single().let { first.substring(it.start, it.end) })
    }
    @Test fun fourMiBAllRawUnitsAvailable() {
        val text = "\\[" + "x".repeat(OutputPolicy.TEXT_BYTES - 4) + "\\]"
        OutputPolicy.requireText(text); val doc = InlineDocument(text)
        assertEquals(FormulaProblem.LENGTH, doc.tokens().single().problem); roundTrip(doc); assertFalse(OutputPolicy.validText(text + "1"))
    }
    @Test fun externalResourcesAndMacrosHaveNoInterpreter() {
        val hostile = "</span><img src=x onerror=bad()>"
        val doc = InlineDocument("$hostile\\(\\includegraphics{file:///image}\\)\\(\\htmlStyle{a}{x}\\)")
        val row = doc.row(0); val result = doc.typeset(row, reading, DesktopPainter())
        assertTrue(result.isEmpty()); assertEquals(doc.text, doc.blocks(row, 360, result).single().original)
    }
}
