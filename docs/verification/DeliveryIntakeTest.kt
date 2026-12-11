package cn.shishu.core

import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class DeliveryIntakeTest {
    private fun start(server: MockWebServer): Snapshot {
        server.start(InetAddress.getByName("127.0.0.1"),0)
        val provider=Provider(baseUrl="http://127.0.0.1:${server.port}/v1",protocol=Protocol.CHAT,model="fixture",vision=true,stream=false,timeoutSeconds=301)
        return Snapshot(providers=listOf(provider),preferences=Preferences(defaultProviderId=provider.id,autoAnalysis=true,autoConsent=true))
    }

    private suspend fun finish(server: MockWebServer, state: Snapshot, proposal: AnalysisProposal, images: List<String> = emptyList()): Snapshot {
        server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("choices") { add(buildJsonObject {
            putJsonObject("message") { put("content",codec.encodeToString(proposal)) };put("finish_reason","stop")
        }) } }.toString()))
        val id=state.tasks.last().id;var running=TaskQueue.claim(state,id,"send");val task=running.tasks.last()
        val artifact=AnalysisPipeline.request(running,task,ProviderApi(true),"synthetic-only",images,{}){running=TaskQueue.markDispatch(running,id,"send")}
        val stored=TaskResults.saveStage(running,id,"send",artifact,TaskStage.APPLY)
        val replay=RecordCodec.decode(RecordCodec.encode(TaskQueue.recover(stored)));val local=TaskQueue.claim(replay,id,"local")
        return TaskQueue.reconcile(local,TaskResults.finish(local,id,"local")).also(Validation::snapshot)
    }

    @Test fun twoDifferentQuestionsUseOnlyTheCropAndHitTheSameNode() = runBlocking {
        val directory=Files.createTempDirectory("intake-pixels").toFile()
        try { MockWebServer().use { server ->
            val initial=start(server);val first=Item();val photo=BufferedImage(24,12,BufferedImage.TYPE_INT_RGB)
            for(row in 0 until 12) for(column in 0 until 24) photo.setRGB(column,row,if(column in 6..17) 0x00ffff else 0xff0000)
            val file=File(directory,"${newId()}.png");ImageIO.write(photo,"png",file)
            val media=Media(file=file.name,sha256=Backup.sha(file),size=file.length(),mime="image/png");val spec=CropSpec(CropRect(.25f,0f,.75f,1f))
            val derived=DerivedImageStore.write(directory,media,spec){out->ImageIO.write(photo.getSubimage(6,0,12,12),"png",out)}
            val reserve=Captures.reserve(Captures.begin(initial,first),first.id,listOf("content://synthetic/page"));val pending=reserve.pendingImages.single().id
            val cropped=Captures.confirmImage(Captures.copied(reserve,pending,media),pending,derived,spec,false)
            val ready=TaskQueue.reconcile(cropped,Captures.finish(cropped,first.id));val payload=ImagePayloads.encode(ready,first.id){File(directory,it.file).readBytes()}
            val sources=listOf(first.id);val changes=listOf(KnowledgeChange(KnowledgeOperation.ADD,"合成来源",sources,localId="@root",node=NodeDraft("函数",KnowledgeType.DOMAIN)),KnowledgeChange(KnowledgeOperation.ADD,"合成来源",sources,localId="@child",node=NodeDraft("单调性",KnowledgeType.CONCEPT,"@root")))
            val stored=finish(server,ready,AnalysisProposal(listOf(OrganizedItem("","比较 f(1) 与 f(2)",knowledge=listOf("@child"))),confidence=Confidence.SUPPORTED,knowledgeChanges=KnowledgeReply(changes,confidence=Confidence.SUPPORTED)),payload)
            val transmitted=server.takeRequest().body.readUtf8();assertTrue(payload.single() in transmitted);assertFalse(Base64.getEncoder().encodeToString(file.readBytes()) in transmitted)
            assertEquals(1,server.requestCount);val node=stored.knowledgePoints.single {it.name=="单调性"};assertEquals("函数",stored.knowledgePoints.single{it.id==node.parentId}.name)
            val second=Item(title="合成第二道题");val again=finish(server,completeIntake(stored,second),AnalysisProposal(listOf(OrganizedItem("","判断所给函数的单调区间",knowledge=listOf(node.id))),confidence=Confidence.SUPPORTED))
            assertEquals(listOf(ItemKind.QUESTION,ItemKind.QUESTION),again.items.map { it.kind });assertEquals(2,again.knowledgePoints.size)
            val index=LibraryProjector().update(again).index;assertEquals(setOf(first.id,second.id),index.related.getValue(node.id).map { it.item.id }.toSet())
            assertTrue(again.items.all { index.rows.getValue(it.id).points.single().id==node.id });assertTrue(again.events.isEmpty() && again.methodAttempts.isEmpty())
            val route=StudyNavState().select(Place.LIBRARY).push(Place.ITEM,second.id);val restored=codec.decodeFromString<StudyNavState>(codec.encodeToString(route.push(Place.NODE,node.id)))
            assertEquals(route,restored.back());assertEquals(2,server.requestCount)
            println("两道独立习题；累计 HTTP 1 → 2 → 浏览/旋转恢复后仍为 2；知识 2 节点、2 个来源；网络只含 12×12 派生图，不含 24×12 原图。")
        } } finally {directory.deleteRecursively()}
    }

    @Test fun onePageReopensAsThreeResultsWithoutSavingASelection() = runBlocking {
        MockWebServer().use { server ->
            val item = Item(title = "三题合成原页")
            val bytes = java.io.ByteArrayOutputStream().use { output ->
                ImageIO.write(BufferedImage(12, 12, BufferedImage.TYPE_INT_RGB), "png", output); output.toByteArray()
            }
            val media = Media(file = "${newId()}.png", sha256 = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, size = bytes.size.toLong(), mime = "image/png")
            val ready = completeIntake(start(server).copy(media = listOf(media), links = listOf(ItemMedia(item.id, media.id, effectiveMediaId = media.id, choice = ImageChoice.WHOLE))), item)
            val proposal = AnalysisProposal((5..7).map { OrganizedItem("", "条件 $it", printedNumber = it.toString()) }, confidence = Confidence.SUPPORTED)
            val stored = finish(server, ready, proposal, ImagePayloads.encode(ready, item.id) { bytes })
            val reopened = RecordCodec.decode(RecordCodec.encode(stored)); val result = IntakeProjector.all(reopened).getValue(item.id)
            assertEquals("已收 3 道", result.summary); assertEquals(listOf("条件 5", "条件 6", "条件 7"), result.openIds.map { reopened.item(it).text })
            assertTrue(result.openIds.all { id -> reopened.links.single { it.itemId == id }.effectiveMediaId == media.id }); assertTrue(reopened.dialogues.single().applications.isEmpty())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun serverReceivesLongRequestOnceThenOnlyExplicitRetryAddsARequest() = runBlocking {
        MockWebServer().use { server ->
            val ready=completeIntake(start(server),Item(title="合成断连题"));val id=ready.tasks.single().id
            var claimed=TaskQueue.claim(ready,id,"first");assertTrue(claimed.tasks.single().manualRetry)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            try {AnalysisPipeline.request(claimed,claimed.tasks.single(),ProviderApi(true),"synthetic-only",emptyList(),{}){claimed=TaskQueue.markDispatch(claimed,id,"first")};fail("服务端已断开，不应返回有效响应")}
            catch (_: IOException) { }
            assertEquals(1,server.requestCount)
            val failed=TaskQueue.fail(claimed,id,"first","合成服务在收到后断开",true);assertEquals(TaskStatus.FAILED,failed.tasks.single().status)
            val reopened=TaskQueue.reconcile(failed,TaskQueue.recover(RecordCodec.decode(RecordCodec.encode(failed))))
            assertEquals(reopened,TaskQueue.claim(reopened,id,"should-not-run"));assertEquals(1,server.requestCount)
            val saved=finish(server,TaskQueue.retry(reopened,id),AnalysisProposal(listOf(OrganizedItem("","合成正文")),confidence=Confidence.SUPPORTED))
            assertEquals(TaskStatus.COMPLETED,saved.tasks.single().status);assertEquals(2,server.requestCount)
            println("301 秒预算；收到 HTTP 后实际断连计数 1，重开/领取仍为 1，明确重试后为 2。")
        }
    }
}
