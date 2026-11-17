package cn.shishu.core

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LongTaskTest {
    private val p = Provider(model = "synthetic", outputTokens = 524288, timeoutSeconds = 6000, tools = true)
    private fun snapshot() = Snapshot(providers = listOf(p), preferences = Preferences(defaultProviderId = p.id))
    private fun client(body: suspend () -> ModelReply) = object : ModelClient {
        override suspend fun complete(p: Provider, key: String, instructions: String, turns: List<Turn>, tools: List<ToolSpec>, onDelta: (String) -> Unit) = body().also { onDelta(it.text) }
    }
    @Test fun simulatedRequestsBeyondOldAgentAndWorkerCutoffsComplete() = runTest {
        val s = snapshot(); val task = StudyTask(kind = TaskKind.EXPLAIN)
        val result = withTimeout(RequestPolicy.stageMillis(s, task)) {
            StudyAgent(client { delay(350_000); ModelReply("先检查定义域") }).run(s, task.kind, null, "完整讲解", "synthetic", {}, {})
        }
        assertEquals("先检查定义域", result.text); assertEquals(350_000L, currentTime)
    }
    @Test fun fourToolRoundsEachReceiveFullSingleRequestBudget() = runTest {
        var requests = 0
        val api = client {
            delay(5_999_000); requests++
            if (requests < 4) ModelReply("", listOf(ToolCall("c$requests", "search_items", "{\"query\":\"导数\"}"))) else ModelReply("未找到相关题目")
        }
        val s = snapshot()
        withTimeout(RequestPolicy.stageMillis(s, StudyTask(kind = TaskKind.SEARCH))) {
            assertEquals(3, StudyAgent(api).run(s, TaskKind.SEARCH, null, "查找题目", "synthetic", {}, {}).toolCount)
        }
        assertEquals(4, requests); assertEquals(23_996_000L, currentTime)
    }
    @Test fun oneRepairIsAllowedAndHasItsOwnRequestBudget() = runTest {
        var requests = 0
        val api = client { delay(5_999_000); requests++; ModelReply(if (requests == 1) "使用洛必达法则" else "使用高中单调性") }
        assertEquals("使用高中单调性", StudyAgent(api).run(snapshot(), TaskKind.EXPLAIN, null, "讲解", "synthetic", {}, {}).text)
        assertEquals(2, requests); assertEquals(11_998_000L, currentTime)
    }
    @Test fun checkOverrideGetsItsOwnLongBudget() = runTest {
        val short = p.copy(id = newId(), timeoutSeconds = 10)
        val s = Snapshot(providers = listOf(p, short), preferences = Preferences(defaultProviderId = short.id, overrides = mapOf(TaskKind.CHECK to p.id)))
        withTimeout(RequestPolicy.stageMillis(s, StudyTask(kind = TaskKind.VARIANT, stage = TaskStage.CHECK))) { delay(5_999_000) }
        assertEquals(5_999_000L, currentTime)
    }
    @Test fun perRequestTimeoutIsFiniteAndUserCancellationIsImmediate() = runTest {
        val api = client { delay(6_001_000); ModelReply("too late") }
        try { StudyAgent(api).run(snapshot(), TaskKind.HINT, null, "提示", "synthetic", {}, {}); fail() } catch (_: TimeoutCancellationException) { }
        assertEquals(6_000_000L, currentTime)
        val job = launch { StudyAgent(api).run(snapshot(), TaskKind.HINT, null, "提示", "synthetic", {}, {}) }
        runCurrent(); val before = currentTime; job.cancelAndJoin(); assertEquals(before, currentTime); assertTrue(job.isCancelled)
    }
    @Test fun longAnswerSkipsOversizeRepairWithoutRepeatingExpensiveGeneration() = runTest {
        var requests = 0; val text = "先审查条件。".repeat(16000) + "使用洛必达"
        val result = StudyAgent(client { requests++; ModelReply(text) }).run(snapshot(), TaskKind.EXPLAIN, null, "讲解", "synthetic", {}, {})
        assertEquals(1, requests); assertEquals(text, result.text); assertTrue(result.audit.label.contains("未重新请求"))
    }
    @Test fun expensiveInterruptionsAndTimeoutsRequireManualRetry() {
        var s = TaskQueue.enqueue(snapshot(), TaskKind.EXPLAIN, request = "讲解")
        val id = s.tasks.single().id; s = TaskQueue.claim(s, id, "lease")
        assertTrue(s.tasks.single().manualRetry)
        assertEquals(TaskStatus.FAILED, TaskQueue.recover(s).tasks.single().status)
        assertEquals(TaskStatus.FAILED, TaskQueue.fail(s, id, "lease", "HTTP 504", true).tasks.single().status)
        val short = s.copy(tasks = s.tasks.map { it.copy(manualRetry = false) })
        assertEquals(TaskStatus.FAILED, TaskQueue.fail(short, id, "lease", "请求超时", true).tasks.single().status)
        s = TaskQueue.stop(s, id)
        assertEquals(s, TaskQueue.partial(s, id, "lease", "迟到结果"))
    }
}
