package cn.shishu.core

import java.awt.*
import java.awt.font.*
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.text.AttributedString
import kotlin.math.ceil

class DesktopFrame(val width: Int, val height: Int, val pixels: IntArray, val baselines: List<Int>) {
    fun marks(start: Int = 0, end: Int = height): Int = (maxOf(0, start) * width until minOf(end, height) * width)
        .count { pixels[it] ushr 24 > 64 }
}

open class DesktopPainter : MathPainter {
    private val context = FontRenderContext(null, true, true)
    private fun font(size: Float, face: MathFace) = Font(when (face) {
        MathFace.SANS -> Font.SANS_SERIF; MathFace.MONO -> Font.MONOSPACED; else -> Font.SERIF
    }, when (face) { MathFace.VARIABLE -> Font.ITALIC; MathFace.BOLD -> Font.BOLD; else -> Font.PLAIN }, 1).deriveFont(size)
    override fun measure(text: String, size: Float, face: MathFace): GlyphSize {
        val type = font(size, face)
        require(type.canDisplayUpTo(text) < 0)
        val line = type.getLineMetrics(text, context)
        return GlyphSize(type.getStringBounds(text, context).width.toFloat(), line.ascent, line.descent)
    }
    private fun draw(graphics: Graphics2D, layout: MathLayout) {
        for (op in layout.operations) when (op) {
            is DrawOp.Glyph -> { graphics.font = font(op.size, op.face); graphics.drawString(op.text, op.left, op.baseline) }
            is DrawOp.Line -> {
                graphics.stroke = BasicStroke(op.stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                graphics.draw(Line2D.Float(op.left, op.top, op.right, op.bottom))
            }
        }
    }
    private fun raster(width: Int, height: Int, color: Int, paint: (Graphics2D) -> Unit): IntArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        graphics.color = Color(color, true)
        try { paint(graphics) } finally { graphics.dispose() }
        return image.getRGB(0, 0, width, height, null, 0, width)
    }
    override fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int) =
        raster(width, height, color) { it.translate(-left, -top); draw(it, layout) }

    fun frame(block: ReaderBlock, width: Int, size: Float, horizontal: Int = 0, color: Int = 0xff17233a.toInt()): DesktopFrame {
        if (block.display) {
            val formula = block.runs.single().layout!!
            val height = formula.height + 16
            val output = raster(width, height, color) {
                it.translate(maxOf(0, (width - formula.width) / 2) - horizontal, 8); draw(it, formula)
            }
            return DesktopFrame(width, height, output, listOf(8 + formula.baseline.toInt()))
        }
        val body = Font("Noto Sans CJK SC", Font.PLAIN, 1).deriveFont(size)
        check(body.canDisplayUpTo("三问中文首尾") == -1)
        val formulas = mutableMapOf<Int, MathLayout>()
        val string = buildString {
            for (run in block.runs) {
                val formula = run.layout
                if (formula == null) append(run.original) else { formulas[length] = formula; append('\uFFFC') }
            }
        }
        val lines = mutableListOf<Pair<TextLayout, Int>>()
        var height = 0
        var start = 0
        for (paragraph in string.split('\n')) {
            val value = AttributedString(paragraph.ifEmpty { " " })
            value.addAttribute(TextAttribute.FONT, body)
            for (index in paragraph.indices) {
                val formula = formulas[index + start] ?: continue
                val graphic = object : GraphicAttribute(ROMAN_BASELINE) {
                    override fun getAscent() = formula.baseline
                    override fun getDescent() = formula.height - formula.baseline
                    override fun getAdvance() = formula.width.toFloat()
                    override fun draw(graphics: Graphics2D, left: Float, baseline: Float) {
                        val child = graphics.create() as Graphics2D
                        child.translate(left.toDouble(), (baseline - ascent).toDouble())
                        this@DesktopPainter.draw(child, formula); child.dispose()
                    }
                }
                value.addAttribute(TextAttribute.CHAR_REPLACEMENT, graphic, index, index + 1)
            }
            val breaker = LineBreakMeasurer(value.iterator, context)
            while (breaker.position < value.iterator.endIndex) {
                val line = breaker.nextLayout(width.toFloat())
                height += ceil(line.ascent).toInt(); lines.add(line to height)
                height += ceil(line.descent + line.leading).toInt()
            }
            start += paragraph.length + 1
        }
        val output = raster(width, height, color) { graphics -> lines.forEach { (line, baseline) -> line.draw(graphics, 0f, baseline.toFloat()) } }
        return DesktopFrame(width, height, output, lines.map { it.second })
    }
}
