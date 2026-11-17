package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

class CropPixelsTest {
    private fun png(image: PixelImage): ByteArray {
        val bitmap = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        bitmap.setRGB(0, 0, image.width, image.height, image.pixels, 0, image.width)
        return ByteArrayOutputStream().also { ImageIO.write(bitmap, "png", it) }.toByteArray()
    }
    private fun marked() = PixelImage(80, 60, IntArray(4800) { index ->
        val x = index % 80; val y = index / 80
        if (x in 20..59 && y in 15..44) 0xFF00FFFF.toInt() else 0xFFFF0000.toInt()
    })
    @Test fun actualEncodedCropContainsOnlySelectedPixelsAndOriginalIsUnchanged() {
        val original = marked(); val saved = original.pixels.copyOf()
        val crop = CropGeometry.crop(original, 1, CropSpec(CropRect(.25f, .25f, .75f, .75f)))
        val decoded = ImageIO.read(png(crop).inputStream())
        assertEquals(40, decoded.width); assertEquals(30, decoded.height)
        for (y in 0 until decoded.height) for (x in 0 until decoded.width) assertEquals(0xFF00FFFF.toInt(), decoded.getRGB(x,y))
        assertArrayEquals(saved, original.pixels)
    }
    @Test fun allEightExifOrientationsHaveKnownCornerOrderIncludingMirrors() {
        val original = PixelImage(2,3, intArrayOf(1,2,3,4,5,6))
        val expected = listOf(intArrayOf(1,2,3,4,5,6), intArrayOf(2,1,4,3,6,5), intArrayOf(6,5,4,3,2,1),
            intArrayOf(5,6,3,4,1,2), intArrayOf(1,3,5,2,4,6), intArrayOf(5,3,1,6,4,2), intArrayOf(6,4,2,5,3,1), intArrayOf(2,4,6,1,3,5))
        for (exif in 1..8) assertArrayEquals("EXIF $exif", expected[exif-1], CropGeometry.orientPixels(original, exif, 0).pixels)
    }
    @Test fun userRotationComposesWithEveryExifOrientation() {
        val original = PixelImage(2,3, intArrayOf(1,2,3,4,5,6))
        fun clockwise(i: PixelImage): PixelImage {
            val rows = (0 until i.height).map { y -> i.pixels.slice(y*i.width until (y+1)*i.width) }
            return PixelImage(i.height, i.width, (0 until i.width).flatMap { x -> rows.reversed().map { it[x] } }.toIntArray())
        }
        for (exif in 1..8) {
            var expected = CropGeometry.orientPixels(original, exif, 0)
            for (turn in 0..3) {
                val actual = CropGeometry.orientPixels(original, exif, turn)
                assertEquals(expected.width, actual.width); assertEquals(expected.height, actual.height); assertArrayEquals(expected.pixels, actual.pixels)
                expected = clockwise(expected)
            }
        }
    }
    @Test fun croppedPixelsMatchVisuallySelectedQuarterAfterRotationAndMirroring() {
        val original = PixelImage(80,60, IntArray(4800) { it })
        for (exif in 1..8) for (turn in 0..3) {
            val whole = CropGeometry.orientPixels(original, exif, turn)
            val cropped = CropGeometry.crop(original, exif, CropSpec(CropRect(0f, 0f, .5f, .5f), turn))
            assertEquals(whole.width/2, cropped.width); assertEquals(whole.height/2, cropped.height)
            for (y in 0 until cropped.height) for (x in 0 until cropped.width) assertEquals(whole.pixels[y*whole.width+x], cropped.pixels[y*cropped.width+x])
        }
    }
    @Test fun boundsRejectOutsideNaNTinyOrInvalidRotation() {
        listOf(CropSpec(CropRect(-.1f,0f,1f,1f)), CropSpec(CropRect(0f,Float.NaN,1f,1f)),
            CropSpec(CropRect(.4f,.4f,.401f,.5f)), CropSpec(quarterTurns = 4)).forEach { spec ->
            assertThrows(IllegalArgumentException::class.java) { CropGeometry.rawBounds(80,60,1,spec) }
        }
    }
    @Test fun fractionalBoundaryRoundsInwardSoOutsidePixelsAreNeverIncluded() {
        val bounds = CropGeometry.rawBounds(100,100,1,CropSpec(CropRect(.105f,.105f,.895f,.895f)))
        assertEquals(PixelBounds(11,11,89,89), bounds)
    }
    @Test fun failedAtomicDerivativeLeavesOriginalAndPreviousOutputIntact() {
        val root = Files.createTempDirectory("crop-atomic").toFile()
        try {
            val originalFile = File(root, "${newId()}.png").apply { writeBytes(png(marked())) }
            val original = Media(file = originalFile.name, sha256 = Backup.sha(originalFile), size = originalFile.length(), mime = "image/png")
            val previous = DerivedImageStore.write(root, original, CropSpec()) { it.write(png(marked())) }
            val previousHash = Backup.sha(File(root, previous.file))
            assertThrows(IllegalStateException::class.java) { DerivedImageStore.write(root, original, CropSpec()) { it.write(byteArrayOf(1,2)); error("synthetic disk failure") } }
            assertEquals(original.sha256, Backup.sha(originalFile)); assertEquals(previousHash, Backup.sha(File(root, previous.file)))
            assertEquals(2, root.listFiles()!!.size); assertTrue(root.listFiles()!!.none { it.extension == "part" })
        } finally { root.deleteRecursively() }
    }
    @Test fun recropAlwaysStartsFromOriginalAndResetRestoresFullContent() {
        val original = marked()
        val first = CropGeometry.crop(original, 1, CropSpec(CropRect(.25f,.25f,.75f,.75f)))
        assertTrue(first.pixels.none { it == 0xFFFF0000.toInt() })
        val reset = CropGeometry.crop(original, 1, CropSpec())
        assertArrayEquals(original.pixels, reset.pixels)
        val left = CropGeometry.crop(original, 1, CropSpec(CropRect(0f,0f,.25f,1f)))
        assertTrue(left.pixels.all { it == 0xFFFF0000.toInt() })
    }
}
