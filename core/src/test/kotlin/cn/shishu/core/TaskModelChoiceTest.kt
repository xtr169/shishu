package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class TaskModelChoiceTest {
    private val firstId = "338c0000-0000-4000-8000-000000000001"
    private val secondId = "338c0000-0000-4000-8000-000000000002"
    private val longModel = "synthetic/" + "long-model-id-".repeat(12) + "/custom"
    private val task = TaskKind.HINT
    private val first = Provider(id = firstId, name = "同名配置", model = longModel, protocol = Protocol.CHAT,
        baseUrl = "https://example.invalid/internal-path-a", effort = "max", stream = false, outputTokens = 4096)
    private val second = first.copy(id = secondId, baseUrl = "https://example.invalid/internal-path-b")

    private fun selected(state: Snapshot) = state.taskModelChoices().single { it.configId == state.preferences.overrides[task] }

    @Test fun fullModelLabelsAreNotKeysEvenForIdenticalNamesModelsProtocolsAndIdPrefixes() {
        val state = Snapshot().withProvider(first).withProvider(second)
        val choices = state.taskModelChoices()
        assertEquals(listOf(null, firstId, secondId), choices.map { it.configId })
        assertEquals(listOf("跟随默认 · $longModel", longModel, longModel), choices.map { it.title })
        assertNotEquals(choices[1].detail, choices[2].detail)
        for (choice in choices) {
            assertFalse((choice.title + choice.detail).contains("338c"))
            assertFalse((choice.title + choice.detail).contains("internal-path"))
            val stored = RecordCodec.decode(RecordCodec.encode(state.withTaskModel(task, choice.configId)))
            assertEquals(choice, selected(stored))
            assertEquals(choice.configId ?: firstId, stored.provider(task).id)
        }
    }

    @Test fun followingAndOverridingSendTheSelectedConfigModelBudgetAndCredentialToItsOwnRoute() = runBlocking {
        MockWebServer().use { server ->
            val alpha = first.copy(baseUrl = server.url("/alpha/v1").toString())
            val beta = second.copy(baseUrl = server.url("/beta/v1").toString())
            val keys = mapOf(firstId to "synthetic-alpha", secondId to "synthetic-beta")
            var state = Snapshot().withProvider(alpha).withProvider(beta)
            val agent = StudyAgent(ProviderApi(true))
            suspend fun verify(expected: Provider, route: String) {
                val chat = expected.protocol == Protocol.CHAT
                val reply = if (chat) """{"choices":[{"message":{"content":"观察条件"},"finish_reason":"stop"}]}"""
                    else """{"output":[{"type":"message","content":[{"type":"output_text","text":"观察条件"}]}],"status":"completed"}"""
                server.enqueue(MockResponse().setBody(reply))
                agent.run(state, task, null, "合成提示请求", keys.getValue(state.provider(task).id), {}, {})
                val request = server.takeRequest(); val body = codec.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertEquals(route, request.path); assertTrue(request.getHeader("Authorization") == "Bearer ${keys.getValue(expected.id)}")
                assertEquals(expected.model, body.getValue("model").jsonPrimitive.content)
                assertEquals(expected.outputTokens, body.getValue(if (chat) "max_completion_tokens" else "max_output_tokens").jsonPrimitive.int)
                assertEquals(expected.effort, (if (chat) body.getValue("reasoning_effort") else body.getValue("reasoning").jsonObject.getValue("effort")).jsonPrimitive.content)
                val choice = selected(state)
                assertEquals(if (choice.configId == null) "跟随默认 · ${expected.model}" else expected.model, choice.title)
                assertTrue(expected.name in choice.detail)
            }
            verify(alpha, "/alpha/v1/chat/completions")
            state = state.withTaskModel(task, secondId); verify(beta, "/beta/v1/chat/completions")
            state = state.withTaskModel(task, firstId).let { it.copy(preferences = it.preferences.copy(defaultProviderId = secondId)) }
            verify(alpha, "/alpha/v1/chat/completions")
            val edited = alpha.copy(name = "新的配置名", model = "custom/new-model", protocol = Protocol.RESPONSES, outputTokens = 8192)
            state = state.withProvider(edited); verify(edited, "/alpha/v1/responses")
            state = state.withTaskModel(task, null); verify(beta, "/beta/v1/chat/completions")
            state = state.copy(preferences = state.preferences.copy(defaultProviderId = firstId)); verify(edited, "/alpha/v1/responses")
            state = state.withTaskModel(task, secondId).withoutProvider(secondId); verify(edited, "/alpha/v1/responses")
            assertFalse(task in state.preferences.overrides); assertEquals(7, server.requestCount)
        }
    }

    @Test fun removingDefaultOrLastConfigLeavesNoPhantomModelOrRetargetedOverride() {
        val base = Snapshot().withProvider(first).withProvider(second).withTaskModel(task, secondId).withTaskModel(TaskKind.CHECK, firstId)
        val next = base.withoutProvider(firstId)
        assertEquals(secondId, next.preferences.defaultProviderId); assertEquals(mapOf(task to secondId), next.preferences.overrides)
        assertEquals(secondId, next.provider(TaskKind.CHECK).id); assertEquals(secondId, selected(next).configId)
        val empty = next.withoutProvider(secondId)
        assertNull(empty.preferences.defaultProviderId); assertTrue(empty.preferences.overrides.isEmpty())
        assertNull(empty.taskModelChoices().single().configId); assertEquals("跟随默认 · 未配置默认模型", selected(empty).title)
        assertThrows(IllegalStateException::class.java) { empty.provider(task) }
        assertThrows(IllegalArgumentException::class.java) { empty.withTaskModel(task, secondId) }
        val noDefault = next.copy(preferences = next.preferences.copy(defaultProviderId = null)).withTaskModel(task, null)
        assertEquals(selected(empty), selected(noDefault)); assertThrows(IllegalStateException::class.java) { noDefault.provider(task) }
        assertEquals(second, noDefault.withTaskModel(task, secondId).provider(task))
    }
}
