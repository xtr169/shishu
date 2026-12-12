package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

internal val reading = ReaderEnvironment(360, 24f, 0xff17233a.toInt(), -1)
internal fun InlineDocument.rows() = (0 until count).map(::row)
internal fun InlineDocument.tokens() = rows().flatMap { it.formulas }

class I13InlineReaderTest {
    private val painter = DesktopPainter()
    @Test fun sizedIntervalsProduceProgressivelyTallerBracketsAroundTheSameAxis() {
        val spans = listOf("big", "Big", "bigg", "Bigg").map { command ->
            val input = "\\${command}l\\lbrack x_1,\\frac{\\pi}{2}\\${command}r\\rparen"
            val layout = requireNotNull(MathParser.layout(input, reading.font, painter))
            assertTrue(layout.verified(painter, reading))
            val bracket = layout.operations.filterIsInstance<DrawOp.Line>()[1]
            assertEquals(bracket.left, bracket.right, .01f)
            assertEquals(layout.baseline - reading.font * .24f, (bracket.top + bracket.bottom) / 2, .01f)
            bracket.bottom - bracket.top
        }
        assertTrue(spans.zipWithNext().all { (smaller, larger) -> smaller < larger })
        assertNull(MathParser.layout("\\Bigl\\unknown x", reading.font, painter))
    }

    @Test fun threeQuestionsShowRealFractionRadicalAndIndex() {
        val doc = InlineDocument("第一问：\\(x_1=\\frac{1}{\\sqrt2}\\)\n第二问：证明\n第三问：代回")
        val row = doc.row(0)
        val result = doc.typeset(row, reading, painter)
        val layout = result.values.single()
        val glyphs = layout.operations.filterIsInstance<DrawOp.Glyph>()
        val rules = layout.operations.filterIsInstance<DrawOp.Line>()
        assertEquals(5, rules.size); assertTrue(glyphs[0].baseline < glyphs[1].baseline)
        assertTrue(glyphs[3].baseline < rules.first().top && rules.first().top < glyphs.last().baseline)
        assertTrue(rules.last().right > glyphs.last().left && rules.last().top < glyphs.last().baseline)
        val paragraph = doc.blocks(row, 360, result).single()
        assertFalse(paragraph.display); assertEquals(doc.text, paragraph.original)
        val frame = painter.frame(paragraph, 360, 24f)
        assertTrue(frame.marks() > 100); assertEquals(3, frame.baselines.size)
    }
    @Test fun adjacentAndMultilineWithDelimitersAndCases() {
        val doc = InlineDocument("\\(\\sin\\alpha\\)\\(\\cos\\beta\\)" +
            "\\[\\begin{aligned}a&=\\left(\\frac{p}{q}\\right)^2\\\\b&=\\begin{cases}x&x>0\\\\-x&x\\le 0\\end{cases}\\end{aligned}\\]")
        val row = doc.row(0); val ink = doc.typeset(row, reading, painter)
        assertEquals(3, ink.size); val blocks = doc.blocks(row, 360, ink)
        assertEquals(listOf(false, true), blocks.map { it.display }); assertEquals(2, blocks.first().runs.size)
        assertTrue(ink.values.last().height > 4 * reading.font)
        assertEquals(listOf("sin", "α", "cos", "β"), ink.values.take(2).flatMap { it.operations }.filterIsInstance<DrawOp.Glyph>().map { it.text })
    }
    @Test fun manyNormalFormulasAreActivelyPaintedBeyondOldLimit() {
        val doc = InlineDocument("\\(x\\)".repeat(100))
        assertEquals(100, doc.rows().sumOf { doc.typeset(it, reading, painter).size })
    }
    @Test fun denseFourMiBIsSeekableWithoutRetainingATokenArray() {
        for (unit in listOf("a", "\r\n", "\u0024x\u0024")) {
            val doc = InlineDocument(unit.repeat(OutputPolicy.TEXT_BYTES / unit.length))
            val last = doc.row(doc.count - 1)
            assertEquals(doc.text.length, last.end); assertTrue(last.end - last.start <= 430)
            assertEquals(0, doc.row(0).start); assertEquals(doc.count - 1, doc.at(doc.text.lastIndex))
        }
    }
    @Test fun excessiveFormulaLineBreaksStayBoundedAndTheNextExpressionStillPaints() {
        val doc = InlineDocument("\\[" + "\r\n".repeat(3800) + "\\]后\\(z\\)")
        val rows = doc.rows()
        assertEquals(doc.text, rows.joinToString("") { doc.text.substring(it.start, it.end) })
        assertTrue(rows.all { it.end - it.start < 500 }); assertEquals(FormulaProblem.LENGTH, rows.first().formulas.single().problem)
        assertEquals(1, rows.sumOf { doc.typeset(it, reading, painter).size })
    }
    @Test fun invalidSyntaxDoesNotSwallowValidNeighbours() {
        for (bad in listOf("\\unknown{p}", "\\href{file}{x}", "\\def\\a{1}", "{".repeat(70) + "x" + "}".repeat(70), "x".repeat(4500))) {
            val doc = InlineDocument("\\(x\\)\\($bad\\)\\(z\\)")
            val blocks = doc.rows().flatMap { doc.blocks(it, reading.width, doc.typeset(it, reading, painter)) }
            assertEquals(doc.text, blocks.joinToString("") { it.original })
            assertEquals(listOf("\\(x\\)", "\\(z\\)"), blocks.flatMap { it.runs }.filter { it.layout != null }.map { it.original })
        }
    }
    @Test fun zeroWidthTimeoutAndCancellationNeverAwardInk() {
        val doc = InlineDocument("\\(x\\)"); val row = doc.row(0); var tick = 0L
        assertTrue(doc.typeset(row, reading.copy(width = 0), painter).isEmpty())
        assertTrue(doc.typeset(row, reading, painter, { tick += 900_000_000; tick }).isEmpty())
        assertThrows(CancellationException::class.java) { doc.typeset(row, reading, painter) { throw CancellationException() } }
        assertTrue(doc.typeset(row, reading, painter).isNotEmpty())
    }
    @Test fun commonHighSchoolCommandsHaveInk() {
        for (source in listOf("\\sum_{i=1}^n i^2", "\\sqrt[3]{a^2+b^2}", "\\vec{AB}\\cdot\\overrightarrow{CD}",
            "\\left|\\log_2 x\\right|\\in\\mathbb{R}", "\\boxed{\\Omega}", "\\text{取}x\\geq 1", "\\sin^2\\theta+\\cos^2\\theta")) {
            val layout = requireNotNull(MathParser.layout(source, 23f, painter))
            assertTrue(source, layout.verified(painter, reading))
        }
    }
    @Test fun onlyOversizedFormulaBecomesHorizontal() {
        val doc = InlineDocument("前\\(a\\)中\\(" + "x+".repeat(120) + "\\Omega\\)后")
        val row = doc.row(0); val ink = doc.typeset(row, reading, painter)
        val blocks = doc.blocks(row, reading.width, ink)
        assertEquals(listOf(false, true, false), blocks.map { it.display })
        val wide = blocks[1]; val end = wide.runs.single().layout!!.width - 360
        val left = painter.frame(wide, 360, reading.font); val right = painter.frame(wide, 360, reading.font, end)
        assertTrue(end > 0 && left.marks() > 0 && right.marks() > 0 && !left.pixels.contentEquals(right.pixels))
    }
}
