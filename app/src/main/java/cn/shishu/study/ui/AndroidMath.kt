package cn.shishu.study.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import cn.shishu.core.*

internal class AndroidMath : MathPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }
    private val faces = mapOf(MathFace.ROMAN to Typeface.SERIF, MathFace.VARIABLE to Typeface.create(Typeface.SERIF, Typeface.ITALIC),
        MathFace.BOLD to Typeface.create(Typeface.SERIF, Typeface.BOLD), MathFace.SANS to Typeface.SANS_SERIF, MathFace.MONO to Typeface.MONOSPACE)

    private fun font(face: MathFace, size: Float) {
        paint.typeface = faces.getValue(face); paint.textSize = size
    }
    override fun measure(text: String, size: Float, face: MathFace): GlyphSize {
        font(face, size)
        require(text.all { it.isWhitespace() || paint.hasGlyph(it.toString()) })
        val metrics = paint.fontMetrics
        return GlyphSize(paint.measureText(text), -metrics.ascent, metrics.descent)
    }
    fun draw(canvas: Canvas, layout: MathLayout, foreground: Int, left: Float = 0f, right: Float = layout.width.toFloat()) {
        paint.color = foreground
        for (operation in layout.operations) when (operation) {
            is DrawOp.Glyph -> {
                if (operation.left - operation.size > right || operation.left + operation.bounds.advance + operation.size < left) continue
                font(operation.face, operation.size)
                canvas.drawText(operation.text, operation.left, operation.baseline, paint)
            }
            is DrawOp.Line -> {
                if (minOf(operation.left, operation.right) - operation.stroke > right || maxOf(operation.left, operation.right) + operation.stroke < left) continue
                paint.strokeWidth = operation.stroke
                canvas.drawLine(operation.left, operation.top, operation.right, operation.bottom, paint)
            }
        }
    }
    override fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int): IntArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.translate(-left.toFloat(), -top.toFloat())
            draw(canvas, layout, color, left.toFloat(), (left + width).toFloat())
            IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        } finally { bitmap.recycle() }
    }
}
