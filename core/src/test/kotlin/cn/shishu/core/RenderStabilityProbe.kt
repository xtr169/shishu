package cn.shishu.core

import kotlinx.serialization.json.*
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

object RenderStabilityProbe {
    private class Raster(val image: BufferedImage) : ReaderPixels {
        override val width = image.width; override val height = image.height
        override val allocationBytes = image.raster.dataBuffer.size * 4
        fun png(): String = ByteArrayOutputStream().use { output ->
            check(ImageIO.write(image, "png", output)); Base64.getEncoder().encodeToString(output.toByteArray())
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        ImageIO.setUseCache(false)
        var shelf = ReaderShelf<Raster>(); var lease: ReaderShelf<Raster>.Lease? = null; var delivery: ReaderDelivery? = null
        var slice: ReaderSlice? = null
        var indices = 0; var acquired = 0; var loads = 0; var layouts = 0; var captures = 0; var releases = 0
        fun detach() { lease?.release(); lease = null; slice = null; delivery?.let { it.release(); releases++ }; delivery = null }
        generateSequence(::readLine).forEach { input ->
            val command = Json.parseToJsonElement(input).jsonObject
            fun int(key: String) = command.getValue(key).jsonPrimitive.int
            val result = buildJsonObject {
                when (command.getValue("op").jsonPrimitive.content) {
                    "reset" -> { detach(); shelf.close(); shelf = ReaderShelf() }
                    "open" -> {
                        detach()
                        val id = int("id"); require(id in 0..15)
                        val variant = int("variant"); val dark = int("dark") == 1; val anchor = int("anchor")
                        val text = "资料标记 ${'A' + id}-$variant\n\\[\\frac{${'A' + id}_{${id + variant}}}{\\sqrt{r^2+1}}=${'a' + id}\\]\n" +
                            "检查有限点与定义域。\n".repeat(32) + "第二段标记\n\\[\\frac{Z_{$id}}{\\sqrt{p^2+1}}\\]\n" + "检验等号条件。\n".repeat(24)
                        val ratio = int("ratio"); require(ratio in 1..4)
                        val width = int("width") * ratio; val font = int("font"); val height = 148 * ratio
                        val env = ReaderEnvironment(width, height, ratio.toFloat(), font / 16f, font.toFloat() * ratio,
                            if (dark) 0xffeff7ff.toInt() else 0xff182332.toInt(), if (dark) 0xff15202d.toInt() else -1, 0, 0, false)
                        val active = shelf.bind(ReaderSource.of("analysis", "synthetic-$id", "assistant"), text, ReaderRevision.of(text, false), env)
                        lease = active
                        val offset = if (anchor == 0) 0 else text.indexOf("第二段标记")
                        if (active.position.offset != offset) check(active.move(active.turn, ReaderPosition(offset)))
                        val card = active.card(active.turn)
                        put("offset", offset); put("foreground", env.foreground and 0xffffff); put("background", env.background and 0xffffff)
                        if (card == null) {
                            indices++; val doc = LongReader.index(text); slice = ReaderSlice.at(doc, active.position)
                            val engine = ReaderDelivery(); delivery = engine; acquired++
                            engine.show(ReaderFrame(doc, slice!!.page, width, env.font, env.foreground, active.source, active.revision,
                                height, offset, false, env.background), { html -> loads++; put("html", html) }, { _, ok -> layouts++; ok(true) })
                            put("edition", engine.edition); put("ticket", engine.ticket); put("kind", "live")
                        } else {
                            put("kind", "pixels"); put("png", active.pixels(active.turn)!!.png()); put("height", card.blockHeight)
                            put("first", card.first); put("end", card.end)
                        }
                    }
                    "capture" -> {
                        val active = requireNotNull(lease); val env = active.environment; val page = requireNotNull(slice)
                        val proof = requireNotNull(ReaderInk.parse(command.getValue("proof").toString(), env.width, env.height, page))
                        active.measured(active.turn, int("height"))
                        val card = active.capture(active.turn, page, proof.first, proof.end) {
                            val bytes = Base64.getDecoder().decode(command.getValue("png").jsonPrimitive.content)
                            val image = ImageIO.read(ByteArrayInputStream(bytes)); require(image.width == env.width && image.height == env.height)
                            val target = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
                            val paint = target.createGraphics(); paint.drawImage(image, 0, 0, null); paint.dispose()
                            if (proof.visible(env.foreground, env.background, target::getRGB)) Raster(target) else null
                        }
                        put("accepted", card != null)
                        if (card != null) {
                            captures++; requireNotNull(delivery).release(); releases++; delivery = null; slice = null
                            put("png", active.pixels(active.turn)!!.png()); put("height", card.blockHeight)
                        }
                    }
                    else -> error("Unknown synthetic probe operation")
                }
                put("indices", indices); put("views", acquired); put("loads", loads); put("layouts", layouts); put("captures", captures)
                put("releases", releases); put("pictures", shelf.pictureCount); put("bytes", shelf.pictureBytes)
            }
            println(result); System.out.flush()
        }
        detach(); shelf.close()
    }
}
