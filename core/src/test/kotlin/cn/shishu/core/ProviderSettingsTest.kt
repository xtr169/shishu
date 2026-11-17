package cn.shishu.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ProviderSettingsTest {
    private val p = Provider(model = "relay/custom-Exact", effort = "max", outputTokens = 524288, timeoutSeconds = 6000)
    @Test fun boundariesAndIntegerOverflowAreRejected() {
        for (tokens in listOf(128, 524288)) for (seconds in listOf(10, 6000)) ProtocolAdapter.validate(p.copy(outputTokens = tokens, timeoutSeconds = seconds))
        for (tokens in listOf(Int.MIN_VALUE, 127, 524289, Int.MAX_VALUE)) assertThrows(IllegalArgumentException::class.java) { ProtocolAdapter.validate(p.copy(outputTokens = tokens)) }
        for (seconds in listOf(Int.MIN_VALUE, 9, 6001, Int.MAX_VALUE)) assertThrows(IllegalArgumentException::class.java) { ProtocolAdapter.validate(p.copy(timeoutSeconds = seconds)) }
        assertEquals(6_000_000L, RequestPolicy.requestMillis(p))
    }
    @Test fun bothProtocolsSendExactBudgetAndEffortWithoutDeclarations() {
        for (protocol in Protocol.entries) {
            val body = ProtocolAdapter.body(p.copy(protocol = protocol), "", emptyList())
            assertEquals(524288, body[if (protocol == Protocol.RESPONSES) "max_output_tokens" else "max_completion_tokens"]!!.jsonPrimitive.int)
            assertEquals("max", if (protocol == Protocol.RESPONSES) body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content else body["reasoning_effort"]!!.jsonPrimitive.content)
            val unset = ProtocolAdapter.body(p.copy(protocol = protocol, effort = ""), "", emptyList())
            assertFalse(unset.containsKey("reasoning")); assertFalse(unset.containsKey("reasoning_effort"))
        }
    }
    @Test fun oldMissingFieldsKeepDefaultsAndDeclarationsAreIgnored() {
        val old = codec.decodeFromString<Provider>("""{"model":"old","effort":"max","supportedEfforts":["high"]}""")
        assertEquals(2048, old.outputTokens); assertEquals(90, old.timeoutSeconds); ProtocolAdapter.validate(old)
        assertEquals(524288, RequestPolicy.newProvider().outputTokens)
        assertEquals(90, RequestPolicy.newProvider().timeoutSeconds)
    }
    @Test fun requestAndTestClientsHaveIndependentTimeouts() {
        val client = ProviderApi().client(p)
        assertEquals(6_000_000, client.callTimeoutMillis); assertEquals(6_000_000, client.readTimeoutMillis)
        assertEquals(20_000, client.connectTimeoutMillis); assertEquals(30_000, client.writeTimeoutMillis)
        val probe = RequestPolicy.testProvider(p)
        assertEquals(128, probe.outputTokens); assertEquals(30, probe.timeoutSeconds); assertEquals("max", probe.effort)
        assertFalse(client.retryOnConnectionFailure)
    }
    @Test fun derivedAgentAndCheckBudgetsUseActualProviders() {
        val check = p.copy(id = newId(), timeoutSeconds = 1800)
        val s = Snapshot(providers = listOf(p, check), preferences = Preferences(defaultProviderId = p.id, overrides = mapOf(TaskKind.CHECK to check.id)))
        assertEquals(30_030_000L, RequestPolicy.agentMillis(p, TaskKind.EXPLAIN))
        assertEquals(24_030_000L, RequestPolicy.agentMillis(p, TaskKind.SEARCH))
        assertEquals(30_090_000L, RequestPolicy.stageMillis(s, StudyTask(kind = TaskKind.EXPLAIN)))
        assertEquals(1_860_000L, RequestPolicy.stageMillis(s, StudyTask(kind = TaskKind.VARIANT, stage = TaskStage.CHECK)))
    }
    @Test fun searchIncludesLastOfLargeListsAndPreservesExactIds() {
        for (count in listOf(81, 501, 1001, 1500)) {
            val ids = (1..count).map { "Relay/Model-$it" }
            val c = ModelCatalog.from(ids.reversed() + ids.first())
            assertEquals(count, c.ids.size); assertEquals(0, c.omitted)
            assertTrue(c.search("model-$count").contains(ids.last()))
            assertTrue(c.search("no-match").isEmpty()); assertEquals(c.ids, c.search(" "))
            assertEquals(ModelCatalog.from(ids).ids, c.ids)
        }
        ProtocolAdapter.validate(p.copy(model = "not/in/catalog"))
    }
    @Test fun excessiveAndInvalidModelsAreReported() {
        val c = ModelCatalog.from((1..10001).map { "m$it" } + listOf("", "a\nb", "a".repeat(201)))
        assertEquals(10000, c.ids.size); assertEquals(4, c.omitted)
    }
    @Test fun cancelledOrStaleCallbacksCannotChangeSelection() {
        val guard = RequestGuard(); var selected = "original"
        val old = guard.begin(); guard.invalidate()
        if (guard.accepts(old)) selected = "stale"
        assertEquals("original", selected)
        val fresh = guard.begin(); if (guard.accepts(fresh)) selected = "Exact/ID"
        assertEquals("Exact/ID", selected)
        assertFalse(guard.accepts(old))
    }
    @Test fun capabilityEvidenceOnlyMatchesExactConfiguration() {
        val e = CapabilityEvidence(CapabilityConfig.of(p), "思考强度", CapabilityStatus.ACCEPTED, "接口接受此参数")
        assertTrue(e.matches(p))
        for (other in listOf(p.copy(model = "other"), p.copy(effort = "high"), p.copy(protocol = Protocol.CHAT), p.copy(baseUrl = "https://other.invalid/v1"), p.copy(tools = true))) assertFalse(e.matches(other))
    }
    @Test fun modelHttpFetchUsesDraftEndpointAndSupportsThousandCandidates() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(buildJsonObject { putJsonArray("data") { (1..1200).forEach { add(buildJsonObject { put("id", "Alias/$it") }) } } }.toString()))
            val result = ProviderApi(true).models(p.copy(baseUrl = server.url("/draft/v1").toString()), "synthetic-key")
            assertTrue(result.search("alias/1200").contains("Alias/1200"))
            val request = server.takeRequest(); assertEquals("/draft/v1/models", request.path)
            assertEquals("Bearer synthetic-key", request.getHeader("Authorization"))
        }
    }
}
