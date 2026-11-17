package cn.shishu.core

import cn.shishu.core.ReviewDialogueTest.Companion.fixture
import cn.shishu.core.ReviewDialogueTest.Companion.tx
import cn.shishu.core.ReviewDialogueTest.Companion.field
import cn.shishu.core.ReviewDialogueTest.Companion.applyFields
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.io.File
import java.util.Base64
import javax.imageio.ImageIO

class ReviewHttpTest {
    private fun wire(p: Protocol, content: String): String = buildJsonObject {
        if (p == Protocol.CHAT) putJsonArray("choices") { add(buildJsonObject { putJsonObject("message") { put("content", content) }; put("finish_reason", "stop") }) }
        else { put("status", "completed"); putJsonArray("output") { add(buildJsonObject { put("type", "message"); putJsonArray("content") { add(buildJsonObject { put("type", "output_text"); put("text", content) }) } }) } }
    }.toString()
    @Test fun bothProtocolsMultiRoundPersistentRequestToApplyRecomputesRealAssessmentsAndReview() = runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            val p = Provider(baseUrl = server.url("/v1").toString(), protocol = protocol, model = "synthetic", stream = false,
                effort = "max", outputTokens = 524288, timeoutSeconds = 6000)
            var s = fixture(false).let { it.copy(providers = listOf(p), preferences = it.preferences.copy(defaultProviderId = p.id, overrides = mapOf(TaskKind.REVIEW to p.id))) }
            val startPriority = ReviewPlanner.choose(s, 5).single().priority
            val d = s.dialogues.single(); val eid = field(s, ReviewKind.ERROR).id
            val oldCount = s.events.size
            repeat(2) { round ->
                s = tx(s) { Dialogues.send(Dialogues.draft(it, d.id, if (round == 0) "只改第一个错因解释，第二个保持" else "第一个引用其实是老师的"), d.id) }
                val task = s.tasks.last(); s = tx(s) { TaskQueue.claim(it, task.id, "http") }
                val active = s.dialogues.single(); val f = active.fields.first { it.id == eid }
                val edited = f.value.copy(error = f.value.error!!.let { if (round == 0) it.copy(explanation = "仅局部解释修正") else it.copy(source = QuoteSource.TEACHER_ANNOTATION) })
                val reply = ReviewReply(dialogueId = d.id, itemId = d.itemId, inputVersion = active.inputVersion, inputDigest = active.inputDigest,
                    revision = active.revision, images = active.images, message = "已提出局部变更，其余未改。仍需确认应用。", unresolved = emptyList(),
                    changes = listOf(ReviewChange(f.id, f.value, edited, "本轮用户说明")))
                server.enqueue(MockResponse().setBody(wire(protocol, codec.encodeToString(reply))))
                val artifact = ReviewRequest.run(s, s.tasks.last(), ProviderApi(true), "synthetic-only", emptyList()) { text -> s = TaskQueue.partial(s, task.id, "http", text) }
                val request = server.takeRequest().body.readUtf8(); assertTrue(request.contains("524288")); assertTrue(request.contains("max")); assertTrue(request.contains(eid))
                if (round == 1) { assertTrue(request.contains("第二个保持")); assertTrue(request.contains("仅局部解释修正")) }
                s = tx(s) { TaskResults.saveStage(it, task.id, "http", artifact, TaskStage.APPLY) }
                s = RecordCodec.decode(RecordCodec.encode(s)) // saved phase survives process/database reopen
                s = tx(s) { TaskQueue.claim(it, task.id, "apply") }; s = tx(s) { TaskResults.finish(it, task.id, "apply") }
                assertEquals(oldCount, s.events.size); assertEquals(2, s.evidenceEvents().size)
                if (round == 1) s = tx(s) { Dialogues.unlock(it, d.id, f.id) }
                s = applyFields(s, listOf(f.id))
            }
            assertEquals(2, server.requestCount); assertEquals(1, s.evidenceEvents().size)
            assertTrue(ReviewPlanner.choose(s, 5).single().priority < startPriority)
            assertEquals(1, Assessments.all(s).single().sampleCount); assertEquals(0, Assessments.all(s).single().independentCount)
            assertEquals(2, s.dialogues.single().applications.size); assertEquals(4, s.reviewTurns.size)
        }
    }
    @Test fun reviewHttpUsesAllEffectiveCropsWithoutOriginalPixelsForBothProtocols() = runBlocking {
        val root = Files.createTempDirectory("review-crops").toFile()
        try {
            var base = fixture(image = true); val id = base.items.single().id
            val originalImage = BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 20) for (x in 0 until 20) originalImage.setRGB(x, y, if (x < 10) 0xFF0000 else 0x00FFFF)
            val originals = (0..1).map { n -> val file = File(root, "${newId()}.png"); ImageIO.write(originalImage,"png",file)
                Media(id = if(n == 0) base.media.single().id else newId(), file=file.name,sha256=Backup.sha(file),size=file.length(),mime="image/png") }
            val spec = CropSpec(CropRect(.5f,0f,1f,1f))
            val crops = originals.map { source -> DerivedImageStore.write(root, source, spec) { out -> ImageIO.write(originalImage.getSubimage(10,0,10,20), "png", out) } }
            base = base.copy(media = originals + crops, links = originals.mapIndexed { i, m -> ItemMedia(id,m.id,effectiveMediaId=crops[i].id,choice=ImageChoice.CROPPED,crop=spec,cropVersion=1,order=i) }, dialogues = emptyList())
            // This synthetic setup stands for an analysis made on these exact crops.
            val t = base.tasks.single().copy(inputDigest = TaskQueue.digest(base,id)); base = base.copy(tasks=listOf(t))
            base = Dialogues.open(base,id,taskId=t.id)
            for(protocol in Protocol.entries) MockWebServer().use { server ->
                val p = Provider(baseUrl=server.url("/v1").toString(),model="synthetic",protocol=protocol,stream=false,vision=true)
                var s = base.copy(providers=listOf(p),preferences=Preferences(defaultProviderId=p.id)); val d=s.dialogues.single()
                s=tx(s){ Dialogues.send(Dialogues.draft(it,d.id,"核对第二张批注"),d.id) }; val task=s.tasks.last()
                s=TaskQueue.claim(s,task.id,"network"); val active=s.dialogues.single()
                val reply=ReviewReply(dialogueId=d.id,itemId=id,inputVersion=d.inputVersion,inputDigest=d.inputDigest,revision=active.revision,images=d.images,
                    message="两个有效范围均已收到，作者仍待说明",changes=emptyList(),unresolved=listOf(field(s,ReviewKind.SEGMENT).id))
                server.enqueue(MockResponse().setBody(wire(protocol,codec.encodeToString(reply))))
                val payload=ImagePayloads.encode(s,id){ File(root,it.file).readBytes() }
                ReviewRequest.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only",payload){}
                val request=server.takeRequest().body.readUtf8()
                assertEquals(2,payload.size); payload.forEach { assertTrue(request.contains(it.substringAfter(','))) }
                originals.forEach { assertFalse(request.contains(Base64.getEncoder().encodeToString(File(root,it.file).readBytes()))) }
                val pixels=ImageIO.read(Base64.getDecoder().decode(payload.first().substringAfter(',')).inputStream())
                assertEquals(10,pixels.width); assertEquals(0xFF00FFFF.toInt(),pixels.getRGB(0,0))
                assertEquals(1,server.requestCount)
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun malformedJsonAndDisconnectedHttpRetainRawButNeverApplyHalfPatch() = runBlocking {
        for(protocol in Protocol.entries) for(disconnect in listOf(false,true)) MockWebServer().use { server ->
            val p=Provider(baseUrl=server.url("/v1").toString(),model="synthetic",protocol=protocol,stream=false)
            var s=fixture().let { it.copy(providers=listOf(p),preferences=Preferences(defaultProviderId=p.id)) }; val d=s.dialogues.single()
            s=tx(s){ Dialogues.send(Dialogues.draft(it,d.id,"核对"),d.id) }; val task=s.tasks.last(); s=TaskQueue.claim(s,task.id,"network")
            val malformed="{\"message\":\"${"局部".repeat(5000)}"
            val response=MockResponse().setBody(wire(protocol,malformed))
            if(disconnect) response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            server.enqueue(response)
            var failed=false
            try { ReviewRequest.run(s,s.tasks.last(),ProviderApi(true),"synthetic-only",emptyList()){ value -> s=TaskQueue.partial(s,task.id,"network",value) } }
            catch(_: Exception) { failed=true; s=TaskQueue.fail(s,task.id,"network","合成中断或JSON无效",true) }
            assertTrue(failed); assertTrue(s.dialogues.single().edits.isEmpty()); assertTrue(s.events.isEmpty())
            assertEquals(TaskStatus.FAILED,s.tasks.last().status); assertTrue(s.messages.any { it.text.isNotEmpty() })
            assertEquals(1,server.requestCount)
        }
    }
}
