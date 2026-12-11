package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AutomaticWorkflowTest {
    @Test fun automaticSaveThroughRealHttpAndCheckpointProducesOnlyLocalKnowledgeForPureProblem() = runBlocking {
        MockWebServer().use { server ->
            val proposal = AnalysisProposal(listOf(OrganizedItem("合成导数题", "求 x² 的导数", knowledge = listOf("导数"))), confidence = Confidence.SUPPORTED)
            server.enqueue(MockResponse().setBody(buildJsonObject {
                putJsonArray("choices") { add(buildJsonObject { putJsonObject("message") { put("content", codec.encodeToString(proposal)) }; put("finish_reason", "stop") }) }
            }.toString()))
            val p = Provider(baseUrl = server.url("/v1").toString(), protocol = Protocol.CHAT, model = "synthetic", effort = "max", supportedEfforts = listOf("max"), stream = false)
            val empty = Snapshot(providers = listOf(p), preferences = Preferences(defaultProviderId = p.id, autoConsent = true, autoAnalysis = true))
            var s = completeIntake(empty, Item(title = "待整理资料", collection = ItemCollection.WRONG))
            val task = s.tasks.single(); s = TaskQueue.markDispatch(TaskQueue.claim(s, task.id, "request"), task.id, "request")
            val reply = ProviderApi(true).complete(p, "synthetic-test-only", Prompts.automaticAnalysis(), listOf(Turn("user", codec.encodeToString(s.items.single().forContext()))))
            val body = codec.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("max", body["reasoning_effort"]!!.jsonPrimitive.content)
            assertTrue(body.toString().contains("禁止输出完整答案"))
            s = TaskResults.saveStage(s, task.id, "request", codec.encodeToString(AnalysisPipeline.parse(reply.text)), TaskStage.APPLY)
            s = RecordCodec.decode(RecordCodec.encode(s))
            s = TaskResults.finish(TaskQueue.claim(s, task.id, "apply"), task.id, "apply")
            Validation.snapshot(s)
            assertEquals(TaskStatus.COMPLETED, s.tasks.single().status); assertEquals(1, s.knowledgePoints.size)
            assertTrue(s.events.isEmpty()); assertTrue(s.items.single().answer.isBlank()); assertEquals(1, server.requestCount)
        }
    }
    @Test fun unsupportedStructureNeverBecomesSuccessfulAnalysis() {
        assertThrows(IllegalArgumentException::class.java) {
            AnalysisPipeline.parse("""{"items":[{"title":"题","text":"题干"}],"answer":"不应自动解题"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnalysisPipeline.parse("""{"items":[],"confidence":"SUPPORTED"}""")
        }
    }
    @Test fun memoryOffStillAllowsCurrentAnalysisWithoutEventsOrCrossTopicState() {
        var s = Snapshot(preferences = Preferences(memoryEnabled = false)).saveItem(Item(title = "当前题", work = "x² 的导数是 x", collection = ItemCollection.WRONG, knowledge = listOf("导数")))
        s = TaskQueue.enqueue(s, TaskKind.ORGANIZE, s.items.single().id); val t = s.tasks.single(); s = TaskQueue.claim(s, t.id, "a")
        val p = AnalysisProposal(listOf(OrganizedItem("题", "求导", knowledge = listOf("导数"))), errors = listOf(ErrorCandidate("导数", ErrorCategory.CALCULATION, "x² 的导数是 x", "系数遗漏", confidence = Confidence.SUPPORTED)), confidence = Confidence.SUPPORTED)
        s = TaskQueue.checkpoint(s, t.id, "a", codec.encodeToString(p), TaskStage.APPLY)
        s = AnalysisPipeline.apply(s, t.id, "a")
        assertEquals(1, s.analyses.single().errors.size); assertTrue(s.events.isEmpty()); assertTrue(Assessments.all(s).isEmpty())
    }
    @Test fun schemaTwoBackupPreservesIndependentKnowledgeAnalysisEvidenceAndTask() {
        val root = java.nio.file.Files.createTempDirectory("v2-backup").toFile()
        try {
            var s = Snapshot().saveItem(Item(title = "当前题", work = "x² 的导数是 x", collection = ItemCollection.WRONG, knowledge = listOf("导数")))
            s = TaskQueue.enqueue(s, TaskKind.ORGANIZE, s.items.single().id); val t = s.tasks.single(); s = TaskQueue.claim(s, t.id, "a")
            val p = AnalysisProposal(listOf(OrganizedItem("题", "求导", knowledge = listOf("导数"))), errors = listOf(ErrorCandidate("导数", ErrorCategory.CALCULATION, "x² 的导数是 x", "系数遗漏", confidence = Confidence.SUPPORTED)), confidence = Confidence.SUPPORTED)
            s = TaskQueue.checkpoint(s, t.id, "a", codec.encodeToString(p), TaskStage.APPLY)
            s = AnalysisPipeline.apply(s, t.id, "a", confirmed=true)
            val out = java.io.ByteArrayOutputStream(); Backup.write(s, root, out)
            Backup.inspect(out.toByteArray().inputStream(), root).use { staged ->
                assertEquals(s, staged.snapshot)
                assertEquals(TopicState.CONSOLIDATE, Assessments.topic(staged.snapshot, s.knowledgePoints.single().id).state)
            }
        } finally { root.deleteRecursively() }
    }

}
