package cn.shishu.core

import kotlin.math.*

data class PixelBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}
data class PixelImage(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong()) }
}

/** The Android region decoder and host pixel tests use these same transforms, including all 8 EXIF orientations. */
object CropGeometry {
    fun validate(spec: CropSpec) {
        val r = spec.rect
        require(spec.quarterTurns in 0..3 && listOf(r.left, r.top, r.right, r.bottom).all { it.isFinite() && it in 0f..1f } &&
            r.left < r.right && r.top < r.bottom) { "裁剪区域越界或过小" }
    }
    fun orientedSize(width: Int, height: Int, exif: Int, turns: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && exif in 1..8 && turns in 0..3)
        val swap = (exif >= 5) xor (turns % 2 == 1)
        return if (swap) height to width else width to height
    }
    // Normalized coordinates at pixel edges, no half-pixel ambiguity.
    private fun orient(x: Double, y: Double, exif: Int): Pair<Double, Double> = when (exif) {
        2 -> 1-x to y; 3 -> 1-x to 1-y; 4 -> x to 1-y; 5 -> y to x
        6 -> 1-y to x; 7 -> 1-y to 1-x; 8 -> y to 1-x; else -> x to y
    }
    private fun inverse(x: Double, y: Double, exif: Int, turns: Int): Pair<Double, Double> {
        var p = x to y
        repeat(turns) { p = p.second to 1-p.first }
        return orient(p.first, p.second, when(exif) { 6 -> 8; 8 -> 6; else -> exif })
    }
    fun rawBounds(width: Int, height: Int, exif: Int, spec: CropSpec): PixelBounds {
        validate(spec)
        val (w, h) = orientedSize(width, height, exif, spec.quarterTurns)
        require((spec.rect.right-spec.rect.left)*w >= 8 && (spec.rect.bottom-spec.rect.top)*h >= 8) { "选区每边至少8像素，请扩大裁剪框" }
        val r = spec.rect
        val corners = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
            .map { inverse(it.first.toDouble(), it.second.toDouble(), exif, spec.quarterTurns) }
        // Inward rounding ensures no unselected outside pixel is uploaded.
        return PixelBounds(ceil(corners.minOf { it.first } * width - 0.0001).toInt().coerceIn(0, width-1),
            ceil(corners.minOf { it.second } * height - 0.0001).toInt().coerceIn(0, height-1),
            floor(corners.maxOf { it.first } * width + 0.0001).toInt().coerceIn(1, width),
            floor(corners.maxOf { it.second } * height + 0.0001).toInt().coerceIn(1, height)).also { require(it.width >= 8 && it.height >= 8) }
    }
    fun orientPixels(image: PixelImage, exif: Int, turns: Int): PixelImage {
        val (w, h) = orientedSize(image.width, image.height, exif, turns)
        if (exif == 1 && turns == 0) return image
        val (ow, oh) = orientedSize(image.width, image.height, exif, 0)
        val output = IntArray(image.pixels.size)
        for (y in 0 until h) for (x in 0 until w) {
            // Integer inverse mapping: no per-pixel Pair/Double allocations for large camera images.
            val ox = when (turns) { 1 -> y; 2 -> ow-1-x; 3 -> ow-1-y; else -> x }
            val oy = when (turns) { 1 -> oh-1-x; 2 -> oh-1-y; 3 -> x; else -> y }
            val sx = when (exif) { 2, 3 -> image.width-1-ox; 5, 6 -> oy; 7, 8 -> image.width-1-oy; else -> ox }
            val sy = when (exif) { 3, 4 -> image.height-1-oy; 5, 8 -> ox; 6, 7 -> image.height-1-ox; else -> oy }
            output[y*w+x] = image.pixels[sy*image.width+sx]
        }
        return PixelImage(w, h, output)
    }
    fun crop(image: PixelImage, exif: Int, spec: CropSpec): PixelImage {
        val b = rawBounds(image.width, image.height, exif, spec)
        val pixels = IntArray(b.width*b.height)
        for (y in 0 until b.height) image.pixels.copyInto(pixels, y*b.width, (b.top+y)*image.width+b.left, (b.top+y)*image.width+b.right)
        return orientPixels(PixelImage(b.width, b.height, pixels), exif, spec.quarterTurns)
    }
    fun rotate(rect: CropRect) = CropRect(1-rect.bottom, rect.left, 1-rect.top, rect.right)
}
