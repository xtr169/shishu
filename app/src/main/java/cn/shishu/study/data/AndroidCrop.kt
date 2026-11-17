package cn.shishu.study.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import cn.shishu.core.*
import java.io.File

/** Call on a worker dispatcher. Region decode avoids allocating the whole high-resolution original. */
object AndroidCrop {
    fun orientation(file: File): Int = ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1).takeIf { it in 1..8 } ?: 1
    fun dimensions(file: File): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        require(options.outWidth >= 8 && options.outHeight >= 8) { "图片无法读取或尺寸过小" }
        return options.outWidth to options.outHeight
    }
    @Suppress("DEPRECATION")
    fun decode(file: File, spec: CropSpec, preview: Boolean = false): Bitmap {
        val (w, h) = dimensions(file); val exif = orientation(file)
        val b = CropGeometry.rawBounds(w, h, exif, spec)
        val maxEdge = if (preview) 1600 else 4096
        val maxPixels = if (preview) 1_500_000 else 8_000_000
        var sample = 1
        while (maxOf(b.width, b.height) / sample > maxEdge || b.width.toLong() * b.height / sample / sample > maxPixels) sample *= 2
        val decoder = requireNotNull(BitmapRegionDecoder.newInstance(file.path, false)) { "此图片不能分区读取，请换用JPEG/PNG" }
        val bitmap = try { requireNotNull(decoder.decodeRegion(Rect(b.left, b.top, b.right, b.bottom), BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        })) { "裁剪读取失败，原图已保留" } } finally { decoder.recycle() }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = PixelImage(bitmap.width, bitmap.height, pixels); bitmap.recycle()
        val oriented = CropGeometry.orientPixels(image, exif, spec.quarterTurns)
        return Bitmap.createBitmap(oriented.pixels, oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
    }
    fun write(original: Media, source: File, directory: File, spec: CropSpec): Media =
        DerivedImageStore.write(directory, original, spec) { out ->
            val bitmap = decode(source, spec)
            try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "裁剪编码失败" } }
            finally { bitmap.recycle() }
        }
}
