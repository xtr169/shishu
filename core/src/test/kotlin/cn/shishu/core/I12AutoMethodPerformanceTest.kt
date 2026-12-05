package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class I12AutoMethodPerformanceTest {
    private val split = KnowledgePoint(name = "分单调段数根", type = KnowledgeType.METHOD, methods = "分段后分别比较端点函数值")
    private val other = KnowledgePoint(name = "配方法", type = KnowledgeType.METHOD)
    private val group = KnowledgePoint(name = "函数", type = KnowledgeType.METHOD_GROUP)
    private val body = "7. 根据单调区间判断根的个数。"
    private val step = "我分单调段数根，分别比较两段端点的函数值。"
    private fun start(work: String = step, server: MockWebServer? = null, protocol: Protocol = Protocol.RESPONSES,
        settings: Preferences = Preferences(autoAnalysis = true, autoConsent = true), item: Item = Item(text = body, work = work,
            workSource = TranscriptSource(TranscriptOrigin.MANUAL), collection = ItemCollection.WRONG)): Snapshot {
        val provider = Provider(model = "synthetic", protocol = protocol, stream = false, baseUrl = server?.url("/v1")?.toString() ?: "https://study.invalid/v1")
        return completeIntake(Snapshot(knowledgePoints = listOf(split, other, group), providers = listOf(provider),
            preferences = settings.copy(defaultProviderId = provider.id)), item)
    }
    private fun proposal() = AnalysisProposal(listOf(OrganizedItem("合成练习", body, methods = listOf(split.id, other.id), printedNumber = "7")),
        confidence = Confidence.SUPPORTED, methodObservations = listOf(MethodObservation(0, "7", split.id, "work", step, MethodOutcome.SUCCESS, "已分段并比较各段端点值")))
    private fun dispatch(s: Snapshot): Snapshot { val id = s.tasks.last().id; return TaskQueue.markDispatch(TaskQueue.claim(s, id, "wire"), id, "wire") }
    private fun finish(sent: Snapshot, raw: String): Snapshot {
        val id = sent.tasks.last().id; val queued = TaskResults.saveStage(sent, id, "wire", raw, TaskStage.APPLY)
        return TaskResults.finish(TaskQueue.claim(queued, id, "local"), id, "local").also(Validation::snapshot)
    }

    @Test fun optionalBadRowsCannotSpoilBodyOrSmuggleScores() {
        val document = codec.encodeToJsonElement(proposal()).jsonObject; val valid = document.getValue("methodObservations").jsonArray.single().jsonObject
        val injected = JsonObject(valid + ("confirmed" to JsonPrimitive(true)) + ("score" to JsonPrimitive(92)))
        fun read(rows: List<JsonElement>) = IntakeAnalysis.decode(JsonObject(document + ("methodObservations" to JsonArray(rows))).toString()).first
        assertEquals(proposal(), read(listOf(injected, JsonNull, valid)))
        assertTrue(read(List(9) { valid }).methodObservations.isEmpty()); assertEquals(body, read(List(99) { valid }).items.single().text)
        assertTrue(IntakeAnalysis.decode(JsonObject(document - "methodObservations").toString()).first.methodObservations.isEmpty())
    }

    @Test fun revokedOrNeverGrantedCollectionDropsEvenALateResponse() {
        for (memory in listOf(true, false)) {
            val sent = dispatch(start()); val id = sent.tasks.single().id
            val off = TaskQueue.reconcile(sent, sent.copy(preferences = if (memory) sent.preferences.copy(memoryEnabled = false) else sent.preferences.copy(autoMethodEvidence = false)))
            val on = TaskQueue.reconcile(off, off.copy(preferences = off.preferences.copy(memoryEnabled = true, autoMethodEvidence = true)))
            val raw = codec.encodeToString(proposal()); assertEquals(on, TaskQueue.partial(on, id, "wire", raw))
            val saved = finish(on, raw); assertEquals(body, saved.items.single().text); assertFalse("methodObservations" in saved.tasks.single().artifact)
            assertTrue(saved.methodAttempts.isEmpty()); assertTrue(saved.messages.isEmpty()); assertFalse("方法观察白名单" in AnalysisPipeline.requestText(on, on.items.single().id, on.tasks.single()))
        }
    }

    @Test fun bothProtocolsOfferOnlyConcreteIdsInOneOrganizeRequest() = runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            val initial = start(server = server, protocol = protocol); val task = initial.tasks.single(); val raw = codec.encodeToString(proposal())
            server.enqueue(MockResponse().setBody(buildJsonObject {
                if (protocol == Protocol.CHAT) putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", raw) }; put("finish_reason", "stop") } }
                else { put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "message"); putJsonArray("content") { addJsonObject { put("type", "output_text"); put("text", raw) } } } } }
            }.toString()))
            var sent = TaskQueue.claim(initial, task.id, "wire")
            val response = AnalysisPipeline.request(sent, task, ProviderApi(true), "synthetic-only", emptyList(), {}) { sent = TaskQueue.markDispatch(sent, task.id, "wire") }
            assertEquals(setOf(split.id, other.id), sent.tasks.single().methodScope.keys)
            val request = server.takeRequest().body.readUtf8(); assertTrue("methodObservations" in request && "方法观察白名单" in request)
            val saved = finish(sent, response); assertEquals(proposal().methodObservations, IntakeAnalysis.decode(saved.tasks.single().artifact).first.methodObservations)
            val attempt = saved.methodAttempts.single(); val row = AutomaticMethods.visible(saved).single().performances.single()
            assertEquals(split.id, row.methodId); assertEquals(step, row.evidence); assertFalse(row.confirmed); assertEquals(Assistance.UNKNOWN, row.assistance)
            assertEquals(EvidenceOrigin.AI_INFERENCE, attempt.origin); assertTrue(Mastery.estimate(saved, split.id)!!.steps.isEmpty())
            val reopened = RecordCodec.decode(RecordCodec.encode(saved)); assertEquals(saved, reopened)
            assertEquals(reopened, IntakeBodies.reuseSaved(reopened, attempt.itemId)); assertEquals(listOf(split.id), AutomaticMethods.visible(reopened).flatMap { it.performances }.map { it.methodId })
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun onlyAnExecutedStepSurvivesScopeAuthorAndBodyChecks() {
        val original = proposal(); val row = original.methodObservations.single()
        val initial = start(work = "$step\n可用配方法，也可构造平方。\n答案是2。")
        val bad = listOf(row.copy(methodId = group.id), row.copy(methodId = newId()), row.copy(methodId = other.id),
            row.copy(quote = "答案是2。"), row.copy(quote = "可用配方法，也可构造平方。", methodId = other.id), row.copy(printedNumber = "8"))
        for (invalid in bad) {
            val saved = finish(dispatch(initial), codec.encodeToString(original.copy(methodObservations = listOf(invalid))))
            assertEquals(body, saved.items.single().text); assertTrue(saved.methodAttempts.isEmpty())
        }
        val teachers = listOf(Item(text = body, work = "教师订正：\n$step", workSource = TranscriptSource(TranscriptOrigin.MANUAL)),
            Item(text = body, work = step), Item(kind = ItemKind.NOTE, collection = ItemCollection.NOTE, text = body, work = step, workSource = TranscriptSource(TranscriptOrigin.MANUAL)))
        for (item in teachers) assertTrue(finish(dispatch(start(item = item)), codec.encodeToString(original)).methodAttempts.isEmpty())
    }

    @Test fun arithmeticObstacleHintAndUnknownHaveDifferentLocalEffects() {
        val original = proposal(); val row = original.methodObservations.single()
        fun run(extra: String, outcome: MethodOutcome, reason: String): Pair<MethodPerformance, MasteryEstimate> {
            val saved = finish(dispatch(start(work = "$step\n$extra")), codec.encodeToString(original.copy(methodObservations = listOf(row.copy(outcome = outcome, reason = reason)))))
            return AutomaticMethods.visible(saved).single().performances.single() to Mastery.estimate(saved, split.id)!!
        }
        val slip = run("我独立完成，最后把 2+3 加成了 6", MethodOutcome.BLOCKED, "分段列式正确，最后加错")
        assertEquals(MethodOutcome.CALCULATION_SLIP, slip.first.outcome); assertTrue(slip.second.steps.isEmpty())
        val blocked = run("不会判断端点是否取到", MethodOutcome.BLOCKED, "分段后不会判断公共端点是否重复计根")
        assertEquals(MethodOutcome.BLOCKED, blocked.first.outcome); assertEquals(Assistance.UNKNOWN, blocked.first.assistance); assertTrue(blocked.second.steps.isEmpty())
        val hint = run("我用了提示", MethodOutcome.SUCCESS, row.reason); assertEquals(Assistance.HINT, hint.first.assistance)
        assertEquals(.275, hint.second.steps.single().weight, 1e-9); assertNull(hint.second.score); assertEquals(0, hint.second.independent)
        val seen = run("我看过解答", MethodOutcome.SUCCESS, row.reason); assertEquals(Assistance.SOLUTION, seen.first.assistance); assertTrue(seen.second.steps.isEmpty())
    }
}
