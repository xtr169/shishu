package cn.shishu.core

import kotlinx.serialization.json.*
import kotlin.math.abs

class ReaderInk private constructor(val wave: Int, val first: Int, val end: Int, val left: Double, val top: Double,
    private val boxes: List<IntArray>) {
    fun visible(foreground: Int, background: Int, pixel: (Int, Int) -> Int): Boolean {
        fun distance(one: Int, two: Int) = maxOf(abs((one shr 16 and 255) - (two shr 16 and 255)),
            abs((one shr 8 and 255) - (two shr 8 and 255)), abs((one and 255) - (two and 255)))
        val contrast = distance(foreground, background)
        return contrast > 0 && boxes.all { box ->
            var count = 0
            val step = kotlin.math.ceil(kotlin.math.sqrt((box[2] - box[0]).toDouble() * (box[3] - box[1]) / 16384)).toInt().coerceAtLeast(1)
            for (row in box[1] until box[3] step step) for (column in box[0] until box[2] step step) {
                val color = pixel(column, row)
                if (color ushr 24 >= 224 && distance(color, foreground) < contrast * .75 && ++count >= 2) return@all true
            }
            false
        }
    }
    companion object {
        fun parse(report: String?, width: Int, height: Int, slice: ReaderSlice): ReaderInk? {
            if (report == null || report.length !in 12..4096) return null
            return runCatching {
                val values = Json.parseToJsonElement(report).jsonArray
                fun int(at: Int) = values[at].jsonPrimitive.int
                fun scroll(at: Int) = values[at].jsonPrimitive.double.also { require(it.isFinite()) }
                require(values.size == 6 && int(0) > 0 && int(1) in slice.start until slice.end && int(2) in int(1) + 1..slice.end)
                val boxes = values[5].jsonArray; require(boxes.size in 1..LongReader.MAX_FORMULAS + 1)
                ReaderInk(int(0), int(1), int(2), scroll(3), scroll(4), boxes.map { box ->
                    val rect = box.jsonArray; require(rect.size == 4)
                    IntArray(4) { rect[it].jsonPrimitive.int }.also {
                        require(it[0] in 0 until width && it[1] in 0 until height && it[2] in it[0]+1..width && it[3] in it[1]+1..height)
                    }
                })
            }.getOrNull()
        }
    }
}
