package cn.shishu.core

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import java.util.UUID

/** Explicit opt-in synthetic archive; never touches an application database or a device. */
object PerformanceFixture {
    @JvmStatic fun main(args: Array<String>) {
        val root = File("build/performance").apply { mkdirs() }
        val mediaDir = File(root, "media").apply { mkdirs() }
        fun id(n: String) = UUID.nameUUIDFromBytes("shishu-synthetic:$n".toByteArray()).toString()
        val image = BufferedImage(1000, 1400, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until image.height) for (x in 0 until image.width) image.setRGB(x, y, if ((x / 100 + y / 100) % 2 == 0) 0xE0F3FF else 0xFFFFFF)
        val file = File(mediaDir, "${id("media")}.png"); ImageIO.write(image, "png", file)
        val media = Media(id = id("media"), file = file.name, sha256 = Backup.sha(file), size = file.length(), mime = "image/png")
        val points = (0 until 60).map { KnowledgePoint(id = id("topic$it"), name = "合成知识$it", chapter = "测试章节${it / 10}") }
        val items = (0 until 5000).map { n -> Item(id = id("item$n"), title = "【合成测试】资料$n", text = "非真实题库。函数与数列测试：\\(f(x)=x^2+1\\)。".repeat(if (n % 10 == 0) 500 else 2),
            updatedAt = n.toLong(), knowledge = listOf(points[n % 60].name)) }
        val s = Snapshot(items = items, media = listOf(media), links = items.map { ItemMedia(it.id, media.id) }, knowledgePoints = points,
            knowledgeLinks = items.mapIndexed { n, i -> ItemKnowledgeLink(i.id, points[n % 60].id) },
            events = items.mapIndexed { n, i -> LearningEvent(id = id("event$n"), itemId = i.id, kind = EvidenceKind.STUCK, detail = "【合成事件】仅用于滚动测试", topicIds = listOf(points[n % 60].id)) },
            messages = items.take(20).mapIndexed { n, i -> Message(id = id("message$n"), itemId = i.id, role = "assistant", text = "【合成讨论】\\(a_n=2n+1\\)\n".repeat(1500)) })
        val archive = File(root, "synthetic-only.zip")
        archive.outputStream().use { Backup.write(s, mediaDir, it) }
        Backup.inspect(archive.inputStream(), File(root, "inspect")).use { check(it.snapshot.items.size == 5000) }
        println("Synthetic fixture verified: ${archive.absolutePath}; no import, installation or device operation performed.")
    }
}
