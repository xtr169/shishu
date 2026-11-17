package cn.shishu.core

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class ProviderApiTest {
    private fun p(protocol: Protocol = Protocol.RESPONSES) = Provider(model = "test-model", protocol = protocol, effort = "max", supportedEfforts = listOf("max"), vision = true, tools = true)
    @Test fun normalizeEndpointsAndRejectCredentialUrls() {
        assertEquals("https://example.com/v1", ProtocolAdapter.base(p().copy(baseUrl = "https://example.com/v1/v1/responses/")))
        assertEquals("https://example.com/custom", ProtocolAdapter.base(p().copy(baseUrl = "https://example.com/custom/chat/completions")))
        assertThrows(IllegalArgumentException::class.java) { ProtocolAdapter.base(p().copy(baseUrl = "https://key:secret@example.com")) }
        assertThrows(IllegalArgumentException::class.java) { ProtocolAdapter.base(p().copy(baseUrl = "http://example.com")) }
    }
    @Test fun maxAndAdvancedSettingsAreNotDowngraded() {
        for (protocol in Protocol.entries) {
            val provider = p(protocol).copy(outputTokens = 3000, stream = false)
            val body = ProtocolAdapter.body(provider, "policy", listOf(Turn("user", "question", listOf("data:image/png;base64,YQ=="))))
            assertEquals("test-model", body["model"]!!.jsonPrimitive.content)
            assertFalse(body["stream"]!!.jsonPrimitive.boolean)
            if (protocol == Protocol.RESPONSES) {
                assertEquals("max", body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
                assertEquals(3000, body["max_output_tokens"]!!.jsonPrimitive.int)
                assertTrue(body.toString().contains("input_image"))
            } else {
                assertEquals("max", body["reasoning_effort"]!!.jsonPrimitive.content)
                assertEquals(3000, body["max_completion_tokens"]!!.jsonPrimitive.int)
                assertTrue(body.toString().contains("image_url"))
            }
        }
        // Legacy declarations are no longer a prerequisite; the selected enum is still validated.
        ProtocolAdapter.body(p().copy(supportedEfforts = emptyList()), "", emptyList())
        assertThrows(IllegalArgumentException::class.java) { ProtocolAdapter.body(p().copy(effort = "invalid"), "", emptyList()) }
    }
    @Test fun taskOverrideWinsAndMissingConfigurationFails() {
        val a = p(); val b = p().copy(name = "识别专用")
        val s = Snapshot(providers = listOf(a, b), preferences = Preferences(defaultProviderId = a.id, overrides = mapOf(TaskKind.ORGANIZE to b.id)))
        assertEquals(b, s.provider(TaskKind.ORGANIZE)); assertEquals(a, s.provider(TaskKind.HINT))
        assertThrows(IllegalStateException::class.java) { Snapshot().provider(TaskKind.HINT) }
    }
    @Test fun realHttpSerializationAndChatSse() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"先看定义域\"},\"finish_reason\":null}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
            val provider = p(Protocol.CHAT).copy(baseUrl = server.url("/v1/").toString())
            val deltas = mutableListOf<String>()
            val reply = ProviderApi(true).complete(provider, "test-only", "高中方法", listOf(Turn("user", "提示")), onDelta = deltas::add)
            assertEquals("先看定义域", reply.text); assertEquals(reply.text, deltas.last())
            val request = server.takeRequest(); assertEquals("/v1/chat/completions", request.path)
            assertEquals("max", codec.parseToJsonElement(request.body.readUtf8()).jsonObject["reasoning_effort"]!!.jsonPrimitive.content)
        }
    }
    @Test fun responsesSseToolIdsSurviveFragmentedArguments() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.output_item.added\",\"item\":{\"type\":\"function_call\",\"id\":\"i1\",\"call_id\":\"c1\",\"name\":\"search_items\",\"arguments\":\"\"}}\n\n" +
                "data: {\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"i1\",\"delta\":\"{\\\"query\\\":\\\"导数\\\"}\"}\n\n" +
                "data: {\"type\":\"response.completed\"}\n\n"))
            val reply = ProviderApi(true).complete(p().copy(baseUrl = server.url("/v1").toString()), "test-only", "policy", listOf(Turn("user", "找题")))
            assertEquals(ToolCall("c1", "search_items", "{\"query\":\"导数\"}"), reply.calls.single())
        }
    }
    @Test fun truncatedStreamIsFailureAndAuthErrorsAreSanitized() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"type\":\"response.output_text.delta\",\"delta\":\"未完成\"}\n\n"))
            server.enqueue(MockResponse().setResponseCode(401).setBody("Authorization: secret echo"))
            val provider = p().copy(baseUrl = server.url("/v1").toString())
            val api = ProviderApi(true)
            try { api.complete(provider, "test-only", "", listOf(Turn("user", "q"))); fail() } catch (e: ProviderFailure) { assertTrue(e.message!!.contains("中断")) }
            try { api.complete(provider, "test-only", "", listOf(Turn("user", "q"))); fail() } catch (e: ProviderFailure) { assertFalse(e.message!!.contains("secret")); assertTrue(e.message!!.contains("认证")) }
        }
    }
    @Test fun cancellationStopsPendingNetworkCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch { ProviderApi(true).complete(p().copy(baseUrl = server.url("/v1").toString()), "test-only", "", listOf(Turn("user", "q"))) }
            delay(150); withTimeout(2000) { job.cancelAndJoin() }; assertTrue(job.isCancelled)
        }
    }
    @Test fun responsesToolContinuationPreservesOpaqueReasoning() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"status":"completed","output":[{"type":"reasoning","id":"r1","summary":[],"encrypted_content":"opaque"},{"type":"function_call","id":"i1","call_id":"c1","name":"search_items","arguments":"{\"query\":\"导数\"}"}]}"""))
            val provider = p().copy(baseUrl = server.url("/v1").toString(), stream = false)
            val reply = ProviderApi(true).complete(provider, "test-only", "policy", listOf(Turn("user", "search")), ToolExecutor.specs)
            val next = ProtocolAdapter.body(provider, "policy", listOf(Turn("assistant", calls = reply.calls, responseItems = reply.continuation), Turn("tool", "[]", callId = "c1")), ToolExecutor.specs)
            assertEquals("opaque", next["input"]!!.jsonArray.first().jsonObject["encrypted_content"]!!.jsonPrimitive.content)
            assertEquals("c1", next["input"]!!.jsonArray.last().jsonObject["call_id"]!!.jsonPrimitive.content)
        }
    }
    @Test fun successfulResponsesCannotEchoCredentialsIntoStoredText() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"status":"completed","error":null,"output":[{"type":"message","content":[{"type":"output_text","text":"server echoed test-only-secret"}]}]}"""))
            val reply = ProviderApi(true).complete(p().copy(baseUrl = server.url("/v1").toString(), stream = false), "test-only-secret", "policy", listOf(Turn("user", "test")))
            assertFalse(reply.text.contains("test-only-secret")); assertTrue(reply.text.contains("脱敏"))
        }
    }
}
