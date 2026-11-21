package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO

class CropPayloadBackupTest {
    private fun fixture(run: (File, Snapshot) -> Unit) {
        val root = Files.createTempDirectory("crop-http-backup").toFile()
        try {
            val image = BufferedImage(80,60,BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 60) for (x in 0 until 80) image.setRGB(x,y, if (x in 20..59 && y in 15..44) 0x00FFFF else 0xFF0000)
            val file = File(root, "${newId()}.png"); ImageIO.write(image,"png",file)
            val original = Media(file = file.name, sha256 = Backup.sha(file), size = file.length(), mime = "image/png")
            val spec = CropSpec(CropRect(.25f,.25f,.75f,.75f))
            val pixels = PixelImage(80,60,image.getRGB(0,0,80,60,null,0,80))
            val crop = CropGeometry.crop(pixels,1,spec)
            val derived = DerivedImageStore.write(root,original,spec) { out ->
                val cropped = BufferedImage(crop.width,crop.height,BufferedImage.TYPE_INT_ARGB)
                cropped.setRGB(0,0,crop.width,crop.height,crop.pixels,0,crop.width); ImageIO.write(cropped,"png",out)
            }
            val item = Item(title = "完整题干", text = "完整条件：求函数的零点", work = "我的原始过程")
            val s = Snapshot(items = listOf(item), media = listOf(original,derived), links = listOf(ItemMedia(item.id,original.id,
                effectiveMediaId = derived.id, choice = ImageChoice.CROPPED, crop = spec, cropVersion = 1)))
            Validation.snapshot(s); run(root,s)
        } finally { root.deleteRecursively() }
    }
    @Test fun bothHttpProtocolsOnlyContainConfirmedCropPixelsAndFullText() = fixture { root,s -> runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            val body = if (protocol == Protocol.CHAT) """{"choices":[{"message":{"content":"已收到"},"finish_reason":"stop"}]}"""
                else """{"output":[{"type":"message","content":[{"type":"output_text","text":"已收到"}]}],"status":"completed"}"""
            server.enqueue(MockResponse().setBody(body))
            val p = Provider(baseUrl = server.url("/v1").toString(), model = "synthetic", protocol = protocol, vision = true, stream = false)
            val id = s.items.single().id
            val payload = ImagePayloads.encode(s,id) { File(root,it.file).readBytes() }
            ProviderApi(true).complete(p,"synthetic-only",Prompts.automaticAnalysis(),listOf(Turn("user",ImageInputs.fullText(s,id),payload)))
            val request = server.takeRequest().body.readUtf8()
            assertTrue(request.contains("完整条件")); assertTrue(request.contains("我的原始过程"))
            val encoded = payload.single().substringAfter(',')
            assertTrue(request.contains(encoded)); assertFalse(request.contains(Base64.getEncoder().encodeToString(File(root,s.media.first().file).readBytes())))
            val actual = ImageIO.read(Base64.getDecoder().decode(encoded).inputStream())
            assertEquals(40,actual.width); assertEquals(30,actual.height)
            for (y in 0 until actual.height) for (x in 0 until actual.width) assertEquals(0xFF00FFFF.toInt(),actual.getRGB(x,y))
        }
    } }
    @Test fun tutoringAndRetryUseTheSameSelectedSource() = fixture { root,base -> runBlocking {
        MockWebServer().use { server ->
            val p = Provider(baseUrl = server.url("/v1").toString(), model = "synthetic", protocol = Protocol.CHAT, vision = true, stream = false)
            val s = base.copy(providers = listOf(p), preferences = Preferences(defaultProviderId = p.id)); val id = s.items.single().id
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"先核对定义域"},"finish_reason":"stop"}]}"""))
                val payload = ImagePayloads.encode(s,id) { File(root,it.file).readBytes() }
                StudyAgent(ProviderApi(true)).run(s,TaskKind.HINT,id,"只给提示","synthetic-only",{}, {},payload)
                val request = server.takeRequest().body.readUtf8()
                assertTrue(request.contains(payload.single().substringAfter(',')))
                assertFalse(request.contains(Base64.getEncoder().encodeToString(File(root,s.media.first().file).readBytes())))
            }
        }
    } }
    @Test fun missingCorruptOrUnconfirmedDerivativeNeverReadsOriginalAsFallback() = fixture { root,s ->
        val id = s.items.single().id; val selected = s.links.single().effectiveMediaId
        val requested = mutableListOf<String>()
        val missing = s.copy(media = s.media.filterNot { it.id == selected })
        assertThrows(IllegalArgumentException::class.java) { ImagePayloads.encode(missing,id) { requested += it.id; File(root,it.file).readBytes() } }
        assertTrue(requested.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { ImagePayloads.encode(s,id) { requested += it.id; byteArrayOf(1) } }
        assertEquals(listOf(selected),requested)
        val unconfirmed = s.copy(links = s.links.map { it.copy(choice = ImageChoice.UNCONFIRMED, effectiveMediaId = null) })
        assertThrows(IllegalArgumentException::class.java) { ImageInputs.selected(unconfirmed,id) }
        val whole = s.copy(links = s.links.map { it.copy(choice = ImageChoice.WHOLE, effectiveMediaId = it.mediaId) })
        assertEquals(s.media.first().id,ImageInputs.selected(whole,id).single().second.id)
    }
    @Test fun countsAndCompleteInputBudgetFailExplicitlyWithoutTruncation() = fixture { _,base ->
        val id = base.items.single().id; val originals = (1..9).map { base.media.first().copy(id = newId(),file = "${newId()}.png") }
        val s = base.copy(media = originals, links = originals.map { ItemMedia(id,it.id,effectiveMediaId=it.id,choice=ImageChoice.WHOLE) })
        assertThrows(IllegalArgumentException::class.java) { ImageInputs.selected(s,id) }
        val long = base.copy(items = base.items.map { it.copy(text = "字".repeat(60000), work = "字".repeat(30000)) })
        assertThrows(IllegalArgumentException::class.java) { ImageInputs.fullText(long,id) }
    }
    @Test fun draftAndRecropBackupRetainsOriginalDerivativePendingAndManualProvenance() = fixture { root,base ->
        val id = base.items.single().id
        var s = Captures.begin(base,base.item(id)); s = Captures.recrop(s,id,base.media.first().id)
        val segment = ImageSegment(mediaId=base.media.first().id, role=MediaRole.ANNOTATION,author=ImageAuthor.TEACHER,text="人工更正",problemIndex=0,attribution="本人核对",confidence=Confidence.CONFIRMED)
        s = Captures.correct(s,id,base.media.first().id,MediaRole.MIXED,listOf(segment))
        s = s.copy(pendingImages=s.pendingImages.map { it.copy(crop=CropSpec(CropRect(.1f,.2f,.9f,.8f),1)) })
        val out = ByteArrayOutputStream(); Backup.write(s,root,out)
        Backup.inspect(out.toByteArray().inputStream(),root).use { staged ->
            assertEquals(s,staged.snapshot); assertEquals(2,staged.snapshot.media.size)
            assertTrue(Captures.blocked(staged.snapshot,id)); assertTrue(staged.snapshot.tasks.isEmpty())
            assertEquals(s,RecordCodec.decode(RecordCodec.encode(staged.snapshot)))
            staged.snapshot.media.forEach { assertEquals(it.sha256,Backup.sha(File(staged.directory,"media/${it.file}"))) }
        }
        assertEquals(s.media.map { it.id }.toSet(),s.referencedMedia())
    }
    @Test fun classroomNoteEditAndBackupKeepFormulaImageCropWorkAndAnnotationSeparate() = fixture { root, base ->
        val preferences = Preferences(importCollection = ItemCollection.NOTE)
        val note = Captures.newItem(preferences, base.items.single().id).copy(title = "课堂例题", text = "\\(x^2+1\\)",
            source = "课堂", reason = "课堂重点", work = "我的代入过程", annotation = "老师圈出的条件")
        val editing = Captures.begin(base.copy(preferences = preferences), base.items.single()).saveItem(note)
        val saved = Captures.finish(editing.saveItem(editing.item(note.id).copy(text = "例：\\(x^2+2\\)")), note.id)
        val archive = ByteArrayOutputStream().also { Backup.write(saved, root, it) }
        Backup.inspect(archive.toByteArray().inputStream(), root).use { staged ->
            val restored = RecordCodec.decode(RecordCodec.encode(staged.snapshot))
            val found = restored.search(SearchFilter(collection = ItemCollection.NOTE, reason = "课堂重点")).single()
            assertEquals(saved.item(note.id), found); assertEquals("例：\\(x^2+2\\)", found.text)
            assertEquals(note.work, found.work); assertEquals(note.annotation, found.annotation); assertEquals(preferences, restored.preferences)
            assertEquals(base.links, restored.links); assertEquals(base.media, restored.media)
            restored.media.forEach { assertEquals(it.sha256, Backup.sha(File(staged.directory, "media/${it.file}"))) }
            assertEquals(base.links.single().effectiveMediaId, ImageInputs.selected(restored, note.id).single().second.id)
        }
    }
    @Test fun historicalAnalysisDerivativeIsRetainedByGarbageCollectionReferences() = fixture { _,base ->
        val id = base.items.single().id; val link=base.links.single()
        val historical = ItemAnalysis(itemId=id,inputVersion=1,taskId=newId(),imageSources=listOf(ImageSource(link.mediaId,link.effectiveMediaId!!,1)))
        val current = base.copy(links=emptyList(),analyses=listOf(historical))
        assertEquals(base.media.map { it.id }.toSet(),current.referencedMedia())
        assertTrue(current.deleteItem(id).referencedMedia().isEmpty())
    }
    @Test fun schemaTwoMigratesWithoutChangingProviderIdentityOrAuthorizingOldWholeImages() = fixture { _,base ->
        val provider=Provider(model="existing",effort="max",outputTokens=524288,timeoutSeconds=6000)
        val old=base.copy(schema=2,providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id),
            links=base.links.map { ItemMedia(it.itemId,it.mediaId,MediaRole.QUESTION) },media=listOf(base.media.first()))
        val upgraded=Migrations.upgrade(old)
        assertEquals(7, upgraded.schema); assertEquals(old.providers,upgraded.providers); assertEquals(old.preferences,upgraded.preferences)
        assertEquals(ImageChoice.UNCONFIRMED,upgraded.links.single().choice)
        assertThrows(IllegalArgumentException::class.java) { ImageInputs.selected(upgraded,base.items.single().id) }
        Validation.snapshot(upgraded)
    }
}
