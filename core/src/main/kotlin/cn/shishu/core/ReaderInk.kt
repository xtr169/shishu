package cn.shishu.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import java.util.concurrent.CancellationException

interface MathPainter : MathMetrics {
    fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int): IntArray
}

private fun distance(first: Int, second: Int) = maxOf(abs((first shr 16 and 255) - (second shr 16 and 255)),
    abs((first shr 8 and 255) - (second shr 8 and 255)), abs((first and 255) - (second and 255)))

fun MathLayout.verified(painter: MathPainter, environment: ReaderEnvironment, checkpoint: () -> Unit = {}): Boolean {
    val color = environment.foreground
    val contrast = distance(color, environment.background)
    if (contrast < 32 || environment.width <= 0 || operations.isEmpty()) return false
    val seen = BooleanArray(operations.size)
    for (top in 0 until height step 512) for (left in 0 until width step 512) {
        checkpoint()
        val across = min(512, width - left)
        val high = min(512, height - top)
        val pixels = painter.pixels(this, color, left, top, across, high)
        if (pixels.size != across * high) return false
        fun marked(column: Int, row: Int): Boolean {
            val pixel = pixels[(row - top) * across + column - left]
            return pixel ushr 24 >= 48 && distance(color, pixel) < contrast / 2
        }
        for (offset in 0 until across) {
            if (top == 0 && marked(left + offset, 0) || top + high == height && marked(left + offset, height - 1)) return false
        }
        for (offset in 0 until high) {
            if (left == 0 && marked(0, top + offset) || left + across == width && marked(width - 1, top + offset)) return false
        }
        fun hasInk(start: Float, upper: Float, end: Float, lower: Float): Boolean {
            val first = max(start.toInt(), left)
            val last = min(ceil(end).toInt(), left + across)
            if (first >= last) return false
            for (row in max(upper.toInt(), top) until min(ceil(lower).toInt(), top + high))
                for (column in first until last) if (marked(column, row)) return true
            return false
        }
        operations.forEachIndexed { index, operation ->
            if (!seen[index]) seen[index] = when (operation) {
                is DrawOp.Glyph -> hasInk(operation.left, operation.baseline - operation.bounds.ascent,
                    operation.left + operation.bounds.advance, operation.baseline + operation.bounds.descent)
                is DrawOp.Line -> {
                    val center = (operation.left + operation.right) / 2
                    val middle = (operation.top + operation.bottom) / 2
                    val radius = operation.stroke + 1f
                    hasInk(center - radius, middle - radius, center + radius, middle + radius)
                }
            }
        }
    }
    return seen.all { it }
}

fun InlineDocument.typeset(row: InlineRow, environment: ReaderEnvironment, painter: MathPainter,
    clock: () -> Long = System::nanoTime, checkpoint: () -> Unit = {}): Map<Int, MathLayout> {
    if (environment.width <= 0) return emptyMap()
    val result = mutableMapOf<Int, MathLayout>()
    val started = clock()
    for (formula in row.formulas) {
        checkpoint()
        if (formula.problem != null) continue
        val begin = clock()
        if (begin - started > 2_000_000_000L) break
        fun progress() {
            checkpoint(); require(clock() - begin <= 800_000_000L)
        }
        try {
            val layout = MathParser.layout(formula.body(text), environment.font, painter, ::progress) ?: continue
            if (layout.verified(painter, environment, ::progress)) {
                progress(); result[formula.start] = layout
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            continue
        } catch (_: OutOfMemoryError) {
            break
        }
    }
    return result
}
