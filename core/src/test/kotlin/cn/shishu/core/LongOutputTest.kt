package cn.shishu.core

import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.TimeUnit

class LongOutputTest {
    private fun json(text: String, protocol: Protocol, finish: String = "stop") = if (protocol == Protocol.CHAT)
        buildJsonObject { putJsonArray("choices") { add(buildJsonObject { put("finish_reason", finish); putJsonObject("message") { put("content", text) } }) } }.toString()
        else buildJsonObject { put("status", if (finish == "stop") "completed" else "incomplete"); putJsonArray("output") { add(buildJsonObject {
            put("type", "message"); putJsonArray("content") { add(buildJsonObject { put("type", "output_text"); put("text", text) }) }
        }) } }.toString()
    private fun sse(text: String, protocol: Protocol): String = if (protocol == Protocol.CHAT)
        "data: " + buildJsonObject { putJsonArray("choices") { add(buildJsonObject { putJsonObject("delta") { put("content", text) }; put("finish_reason", "stop") }) } } + "\n\ndata: [DONE]\n\n"
        else "data: " + buildJsonObject { put("type", "response.output_text.delta"); put("delta", text) } + "\n\ndata: {\"type\":\"response.completed\"}\n\n"
    private fun provider(server: MockWebServer, protocol: Protocol, stream: Boolean) = Provider(model = "synthetic", protocol = protocol,
        baseUrl = server.url("/v1").toString(), effort = "max", stream = stream, outputTokens = 524288, timeoutSeconds = 6000)

    @Test fun bothProtocolsAndTransportsPreserveOverTwoMegabytesThroughSqliteAndBackup() = runBlocking {
        val text = "中文数学abc\n".repeat(150000) + "唯一结尾😀"
        assertTrue(text.length > 80000); assertTrue(OutputPolicy.bytes(text) > 2_000_000)
        for (protocol in Protocol.entries) for (stream in listOf(false, true)) {
            MockWebServer().use { server ->
                val body = if (stream) sse(text, protocol) else json(text, protocol)
                server.enqueue(MockResponse().setHeader("Content-Type", if (stream) "text/event-stream" else "application/json").setBody(body))
                var partial = ""
                val reply = ProviderApi(true).complete(provider(server, protocol, stream), "synthetic-key", "", listOf(Turn("user", "q")), onDelta = { partial = it })
                assertEquals(text, reply.text); assertEquals(text, partial)
                var s = TaskQueue.enqueue(Snapshot(), TaskKind.EXPLAIN, request = "讲解")
                val id = s.tasks.single().id; s = TaskQueue.claim(s, id, "l")
                s = TaskQueue.partial(s, id, "l", partial)
                assertEquals(text, s.messages.last().text)
                s = TaskResults.saveStage(s, id, "l", codec.encodeToString(SavedAnswer(reply.text)), TaskStage.APPLY)
                s = reopen(s)
                s = TaskQueue.claim(s, id, "apply"); s = TaskResults.finish(s, id, "apply")
                assertEquals(text, s.messages.last().text); assertEquals("完成", s.messages.last().status)
                assertTrue(s.tasks.single().artifact.isEmpty())
                s = reopen(s); backup(s).let { assertEquals(s, it); assertEquals(text, it.messages.last().text) }
                val request = codec.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
                assertEquals(524288, request[if (protocol == Protocol.CHAT) "max_completion_tokens" else "max_output_tokens"]!!.jsonPrimitive.int)
            }
        }
    }
    private fun reopen(s: Snapshot): Snapshot {
        val dir = Files.createTempDirectory("long-sqlite").toFile()
        try {
            val rows = RecordCodec.encode(s)
            assertTrue(rows.any { it.type.startsWith("chunk:") })
            assertTrue(rows.all { OutputPolicy.bytes(it.payload) < 100_000 })
            val url = "jdbc:sqlite:${dir.resolve("records.sqlite")}"; Class.forName("org.sqlite.JDBC")
            DriverManager.getConnection(url).use { db ->
                db.createStatement().execute("CREATE TABLE records(type TEXT, id TEXT, owner TEXT, payload TEXT, PRIMARY KEY(type,id))")
                db.autoCommit = false
                db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { q -> rows.forEach { row ->
                    q.setString(1, row.type); q.setString(2, row.id); q.setString(3, row.owner); q.setString(4, row.payload); q.addBatch()
                }; q.executeBatch() }; db.commit()
            }
            return DriverManager.getConnection(url).use { db -> db.createStatement().executeQuery("SELECT * FROM records ORDER BY id DESC").use { q ->
                val read = mutableListOf<LogicalRecord>(); while (q.next()) read += LogicalRecord(q.getString(1), q.getString(2), q.getString(3), q.getString(4))
                RecordCodec.decode(read)
            } }
        } finally { dir.deleteRecursively() }
    }
    private fun backup(s: Snapshot): Snapshot {
        val dir = Files.createTempDirectory("long-backup").toFile()
        try { val zip = ByteArrayOutputStream(); Backup.write(s, dir, zip)
            return Backup.inspect(zip.toByteArray().inputStream(), dir).use { it.snapshot }
        } finally { dir.deleteRecursively() }
    }
    @Test fun backupMetadataCanExceedOldEightMegabyteLimit() {
        val text = "a".repeat(3 * 1024 * 1024)
        val s = Snapshot(messages = (1..3).map { Message(role = "assistant", text = text) })
        assertEquals(s, backup(s))
    }
    @Test fun visibleLimitPreservesExactPrefixAndNeverMarksCompletion() = runBlocking {
        val text = "a".repeat(OutputPolicy.TEXT_BYTES + 3000)
        for (protocol in Protocol.entries) for (stream in listOf(false, true)) MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", if (stream) "text/event-stream" else "application/json").setBody(if (stream) sse(text, protocol) else json(text, protocol)))
            var partial = ""
            try { ProviderApi(true).complete(provider(server, protocol, stream), "synthetic-key", "", emptyList(), onDelta = { partial = it }); fail() }
            catch (e: ProviderFailure) { assertTrue(e.message!!.contains("4 MiB")); assertTrue(e.message!!.contains("不完整")) }
            assertEquals(OutputPolicy.TEXT_BYTES, partial.length); assertEquals(text.take(OutputPolicy.TEXT_BYTES), partial)
        }
    }
    @Test fun interruptedJsonAndLengthFinishRetainTextForBothProtocols() = runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            val body = json("接收部分".repeat(30000), protocol)
            server.enqueue(MockResponse().setBody(body.take(body.length - 300)))
            server.enqueue(MockResponse().setBody(json("预算用尽时的正文", protocol, "length")))
            var partial = ""
            try { ProviderApi(true).complete(provider(server, protocol, false), "synthetic-key", "", emptyList(), onDelta = { partial = it }); fail() } catch (_: ProviderFailure) { }
            assertTrue(partial.length > 80000)
            try { ProviderApi(true).complete(provider(server, protocol, false), "synthetic-key", "", emptyList(), onDelta = { partial = it }); fail() } catch (_: ProviderFailure) { }
            assertEquals("预算用尽时的正文", partial)
        }
    }
    @Test fun delayedFirstChunkIdleAndHttpFailuresAreHandledWithoutRetryOrSecretEcho() = runBlocking {
        for (protocol in Protocol.entries) MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse("延迟正文", protocol))
                .setHeadersDelay(100, TimeUnit.MILLISECONDS).throttleBody(16, 10, TimeUnit.MILLISECONDS))
            assertEquals("延迟正文", ProviderApi(true).complete(provider(server, protocol, true), "synthetic-key", "", emptyList()).text)
            for (code in listOf(400, 422, 504)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody("Authorization: Bearer synthetic-key\nprivate-error"))
                try { ProviderApi(true).complete(provider(server, protocol, true), "synthetic-key", "", emptyList()); fail() }
                catch (e: ProviderFailure) { assertEquals(code, e.httpCode); assertFalse(e.message!!.contains("synthetic-key")); assertFalse(e.message!!.contains("private-error")) }
            }
            assertEquals(4, server.requestCount)
        }
    }
    @Test fun chunkCodecAndPagingPreserveUnicodeAndRejectMissingChunks() {
        val text = "中😀".repeat(30000)
        val s = Snapshot(messages = listOf(Message(role = "assistant", text = text)))
        val rows = RecordCodec.encode(s); assertEquals(s, RecordCodec.decode(rows.reversed()))
        assertThrows(IllegalArgumentException::class.java) { RecordCodec.decode(rows.filterNot { it.type == "chunk:message" && it.id.endsWith("#1") }) }
        val pages = (0..text.length / OutputPolicy.PAGE_CHARS).joinToString("") { OutputPolicy.page(text, it) }
        assertEquals(text, pages)
        assertEquals(text.toByteArray().size.toLong(), OutputPolicy.bytes(text))
        assertThrows(IllegalArgumentException::class.java) { OutputPolicy.requireText("中".repeat(OutputPolicy.TEXT_BYTES / 3 + 1)) }
    }
    @Test fun partialAndFinalCheckArtifactsAreNeverSilentlyTrimmed() {
        var s = TaskQueue.enqueue(Snapshot(), TaskKind.CHECK, request = "复核")
        val id = s.tasks.single().id; s = TaskQueue.claim(s, id, "l")
        val text = "检查".repeat(100000)
        s = TaskQueue.partial(s, id, "l", text); assertEquals(text, s.messages.last().text)
        s = TaskResults.saveStage(s, id, "l", text, TaskStage.APPLY, check = true)
        assertEquals(text, s.tasks.single().checkArtifact); Validation.snapshot(s)
    }
    @Test fun finishWithoutDeltaCannotTurnTruncationIntoSuccess() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"已收到的部分\"}}]}\n\n" +
                "data: {\"choices\":[{\"finish_reason\":\"length\"}]}\n\ndata: [DONE]\n\n"))
            var partial = ""
            try { ProviderApi(true).complete(provider(server, Protocol.CHAT, true), "synthetic-key", "", emptyList(), onDelta = { partial = it }); fail() }
            catch (e: ProviderFailure) { assertTrue(e.message!!.contains("不完整")) }
            assertEquals("已收到的部分", partial)
        }
    }
    @Test fun invalidHeadersAndStreamingEchoesCannotExposeCredentials() = runBlocking {
        MockWebServer().use { server ->
            val p = provider(server, Protocol.CHAT, true)
            try { ProviderApi(true).complete(p, "synthetic-密钥", "", emptyList()); fail() }
            catch (e: IllegalArgumentException) { assertFalse(e.message!!.contains("synthetic-")); assertFalse(e.message!!.contains("Authorization")) }
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"开头synthetic-\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"key结尾\"},\"finish_reason\":\"stop\"}]}\n\n"))
            val snapshots = mutableListOf<String>()
            val result = ProviderApi(true).complete(p, "synthetic-key", "", emptyList(), onDelta = snapshots::add)
            assertTrue(snapshots.none { it.contains("synthetic-") }); assertFalse(result.text.contains("synthetic-key"))
            assertTrue(result.text.contains("脱敏")); assertEquals(result.text, snapshots.last())
        }
    }
    @Test fun stableRecordsAreReusedAcrossUnrelatedUpdates() {
        val message = Message(role = "assistant", text = "旧记录".repeat(30000))
        val original = Snapshot(messages = listOf(message))
        val encoder = RecordCodec.Encoder(); val before = encoder.encode(original)
        val after = encoder.encode(original.copy(preferences = Preferences(theme = "dark")))
        assertTrue(before.filter { it.type == "chunk:message" }.all { old -> after.any { it === old } })
        val shorter = original.copy(messages = listOf(message.copy(text = "缩短")))
        assertFalse(encoder.encode(shorter).any { it.type.startsWith("chunk:") })
        assertEquals(shorter, RecordCodec.decode(encoder.encode(shorter)))
    }
    @Test fun unicodeSplitAcrossDeltasCountsBytesOnceAndNeverStoresBrokenCharacters() {
        var partial = ""
        val output = VisibleOutput({ partial = it }, limit = 7, clock = { 0L })
        output.append("\uD83D"); output.flush(); assertEquals("", partial)
        output.append("\uDE00abc"); output.flush()
        assertEquals("😀abc", partial); assertEquals(7L, OutputPolicy.bytes(partial))
        assertThrows(ProviderFailure::class.java) { output.append("x") }
        assertEquals("😀abc", output.value())
        assertFalse(OutputPolicy.validText("broken\uD800"))
    }
    @Test fun wireBudgetCountsCrLfAndNonAsciiBeforeDecoding() {
        val wire = "data: 中\r\n\r\n"
        val bytes = wire.toByteArray().size.toLong()
        assertEquals(wire, boundedResponseSource(okio.Buffer().writeUtf8(wire), bytes).readUtf8())
        assertThrows(ProviderFailure::class.java) { boundedResponseSource(okio.Buffer().writeUtf8(wire), bytes - 1).readUtf8() }
    }
}
