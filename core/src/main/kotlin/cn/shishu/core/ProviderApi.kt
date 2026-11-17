package cn.shishu.core

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ToolCall(val id: String, val name: String, val arguments: String)
data class Turn(val role: String, val text: String = "", val images: List<String> = emptyList(),
    val calls: List<ToolCall> = emptyList(), val callId: String? = null, val responseItems: List<JsonObject> = emptyList())
data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)
data class ModelReply(val text: String, val calls: List<ToolCall> = emptyList(), val continuation: List<JsonObject> = emptyList())
class ProviderFailure(message: String, val httpCode: Int? = null) : IOException(message)

/** Count transport bytes before UTF-8 decoding, including CRLF, comments and framing. */
internal fun boundedResponseSource(source: BufferedSource, limit: Long): BufferedSource = object : ForwardingSource(source) {
    private var received = 0L
    override fun read(sink: Buffer, byteCount: Long): Long {
        val count = super.read(sink, minOf(byteCount, limit - received + 1))
        if (count > 0) received += count
        if (received > limit) throw ProviderFailure("流式响应达到64 MiB传输安全上限；已保留已解析内容，内容不完整")
        return count
    }
}.buffer()

object ProtocolAdapter {
    fun base(provider: Provider, allowTestHttp: Boolean = false): String {
        val url = provider.baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: throw IllegalArgumentException("Base URL 格式无效，请填写 HTTPS 接口地址")
        require(url.username.isBlank() && url.password.isBlank() && url.query == null && url.fragment == null) { "Base URL 不能包含凭证、查询或片段" }
        require(url.isHttps || (allowTestHttp && url.host in setOf("localhost", "127.0.0.1"))) { "提供商必须使用 HTTPS" }
        var path = url.encodedPath.trimEnd('/')
        for (suffix in listOf("/chat/completions", "/responses", "/models")) if (path.endsWith(suffix)) path = path.removeSuffix(suffix)
        while (path.endsWith("/v1/v1")) path = path.removeSuffix("/v1")
        if (path.isEmpty()) path = "/v1"
        return url.newBuilder().encodedPath(path).build().toString().trimEnd('/')
    }
    fun validate(p: Provider) {
        require(p.model.isNotBlank() && p.model.length <= ModelCatalog.MAX_ID_LENGTH && p.model.none(Char::isISOControl)) { "请填写模型 ID" }
        require(p.outputTokens in RequestPolicy.MIN_TOKENS..RequestPolicy.MAX_TOKENS) { "输出上限需为 128–524288 token" }
        RequestPolicy.requestMillis(p)
        require(p.effort in RequestPolicy.efforts) { "未知思考强度" }
    }
    fun body(p: Provider, instructions: String, turns: List<Turn>, tools: List<ToolSpec> = emptyList()): JsonObject {
        validate(p)
        require(turns.size <= 40 && tools.size <= 8) { "请求上下文或工具过多" }
        require(turns.sumOf { it.text.length.toLong() } <= OutputPolicy.CONTEXT_CHARS) { "文字上下文超过预算，请缩小请求范围" }
        require(p.vision || turns.none { it.images.isNotEmpty() }) { "当前配置未声明支持图片" }
        require(p.tools || tools.isEmpty()) { "当前模型未声明支持工具调用，无法执行 Agent 检索" }
        return buildJsonObject {
            put("model", p.model); put("stream", p.stream); put("store", false)
            if (p.protocol == Protocol.RESPONSES) {
                put("instructions", instructions); put("max_output_tokens", p.outputTokens)
                if (p.effort.isNotEmpty()) putJsonObject("reasoning") { put("effort", p.effort) }
                if (tools.isNotEmpty() && p.effort.isNotEmpty()) put("include", JsonArray(listOf(JsonPrimitive("reasoning.encrypted_content"))))
                putJsonArray("input") { turns.forEach { turn ->
                    if (turn.role == "tool") add(buildJsonObject { put("type", "function_call_output"); put("call_id", turn.callId); put("output", turn.text) })
                    else if (turn.responseItems.isNotEmpty()) turn.responseItems.forEach { add(it) }
                    else {
                        if (turn.text.isNotEmpty() || turn.images.isNotEmpty()) add(buildJsonObject {
                            put("role", turn.role)
                            putJsonArray("content") {
                                add(buildJsonObject { put("type", if (turn.role == "assistant") "output_text" else "input_text"); put("text", turn.text) })
                                turn.images.forEach { img -> add(buildJsonObject { put("type", "input_image"); put("image_url", img) }) }
                            }
                        })
                        turn.calls.forEach { call -> add(buildJsonObject { put("type", "function_call"); put("call_id", call.id); put("name", call.name); put("arguments", call.arguments) }) }
                    }
                } }
            } else {
                put("max_completion_tokens", p.outputTokens)
                if (p.effort.isNotEmpty()) put("reasoning_effort", p.effort)
                putJsonArray("messages") {
                    add(buildJsonObject { put("role", "system"); put("content", instructions) })
                    turns.forEach { turn -> add(buildJsonObject {
                        put("role", turn.role)
                        if (turn.role == "tool") put("tool_call_id", turn.callId)
                        if (turn.images.isEmpty()) put("content", turn.text) else putJsonArray("content") {
                            add(buildJsonObject { put("type", "text"); put("text", turn.text) })
                            turn.images.forEach { img -> add(buildJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", img) } }) }
                        }
                        if (turn.calls.isNotEmpty()) putJsonArray("tool_calls") { turn.calls.forEach { call -> add(buildJsonObject {
                            put("id", call.id); put("type", "function"); putJsonObject("function") { put("name", call.name); put("arguments", call.arguments) }
                        }) } }
                    }) }
                }
            }
            if (tools.isNotEmpty()) putJsonArray("tools") { tools.forEach { tool -> add(buildJsonObject {
                put("type", "function")
                if (p.protocol == Protocol.RESPONSES) { put("name", tool.name); put("description", tool.description); put("parameters", tool.parameters) }
                else putJsonObject("function") { put("name", tool.name); put("description", tool.description); put("parameters", tool.parameters) }
            }) } }
        }
    }
}

interface ModelClient {
    suspend fun complete(p: Provider, key: String, instructions: String, turns: List<Turn>, tools: List<ToolSpec> = emptyList(), onDelta: (String) -> Unit = {}): ModelReply
}

class ProviderApi(private val allowTestHttp: Boolean = false) : ModelClient {
    private val baseClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    internal fun client(p: Provider): OkHttpClient {
        RequestPolicy.requestMillis(p)
        return baseClient.newBuilder().connectTimeout(RequestPolicy.CONNECT_SECONDS, TimeUnit.SECONDS).writeTimeout(RequestPolicy.WRITE_SECONDS, TimeUnit.SECONDS)
        .readTimeout(p.timeoutSeconds.toLong(), TimeUnit.SECONDS).callTimeout(p.timeoutSeconds.toLong(), TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    }
    private fun request(p: Provider, key: String, suffix: String): Request.Builder {
        require(key.isNotBlank()) { "尚未配置此提供商的 API Key，请到设置填写" }
        require(key.length <= 4096 && key.all { it.code in 33..126 }) { "API Key 格式错误，请移除空格、换行或非ASCII字符" }
        return Request.Builder().url(ProtocolAdapter.base(p, allowTestHttp) + suffix).header("Authorization", "Bearer $key")
    }
    suspend fun models(p: Provider, key: String): ModelCatalog = execute(client(RequestPolicy.testProvider(p)), request(p, key, "/models").get().build()) { response ->
        val values = parseObject(readBounded(response.body!!, 8L * 1024 * 1024))["data"]?.jsonArray
            ?: throw ProviderFailure("模型列表格式不支持，可直接手工输入模型 ID")
        val ids = values.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
        val safe = ids.filterNot { it.contains(key) }
        val catalog = ModelCatalog.from(safe)
        catalog.copy(omitted = catalog.omitted + values.size - safe.size)
    }
    override suspend fun complete(p: Provider, key: String, instructions: String, turns: List<Turn>, tools: List<ToolSpec>, onDelta: (String) -> Unit): ModelReply {
        val body = ProtocolAdapter.body(p, instructions, turns, tools).toString()
        require(body.length <= 24_000_000) { "请求图片或上下文过大，请减少图片" }
        val request = request(p, key, if (p.protocol == Protocol.RESPONSES) "/responses" else "/chat/completions")
            .post(body.toRequestBody("application/json".toMediaType())).build()
        val clean: (String) -> String = { it.replace(key, "[密钥已脱敏]") }
        fun publish(value: String, complete: Boolean = false) {
            // Withhold an unfinished credential at the end of a streaming snapshot.
            val trailing = if (complete) 0 else (minOf(key.length - 1, value.length) downTo 1).firstOrNull { value.endsWith(key.take(it)) } ?: 0
            val safe = clean(value.dropLast(trailing))
            val end = OutputPolicy.prefixEnd(safe, OutputPolicy.TEXT_BYTES.toLong())
            onDelta(safe.substring(0, end))
            if (end < safe.length) throw ProviderFailure("脱敏后正文达到4 MiB安全上限；已保留接收部分，内容不完整")
        }
        val reply = execute(client(p), request) { response ->
            if (p.stream && response.header("Content-Type", "")!!.contains("text/event-stream")) readStream(response.body!!, p.protocol) { publish(it) }
            else readJsonReply(response.body!!, p.protocol) { publish(it) }
        }
        publish(reply.text, complete = true)
        return reply.copy(text = clean(reply.text), calls = reply.calls.map { it.copy(arguments = clean(it.arguments)) })
    }
    private suspend fun <T> execute(client: OkHttpClient, request: Request, parse: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(ProviderFailure(if (e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException) "请求超时，可减少输出上限或延长超时后重试" else "网络连接失败，资料仍保存在本机，可联网后重试"))
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (!response.isSuccessful) throw ProviderFailure(httpError(response.code), response.code)
                        val result = parse(response)
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(when (e) { is ProviderFailure -> e; is java.io.InterruptedIOException -> ProviderFailure("请求超时；已保存接收部分，请手动重试（可能再次计费）"); else -> ProviderFailure("服务响应不完整或格式不兼容，已保存接收部分；请检查协议与模型能力后重试") })
                    }
                }
            }
        })
    }
    private fun httpError(code: Int) = when(code) {
        401, 403 -> "认证失败或无模型权限（HTTP $code），请检查 Key 与提供商"
        404 -> "接口路径或模型不存在（HTTP 404），请检查 Base URL、协议和模型 ID"
        400, 422 -> "模型拒绝参数（HTTP $code）；输出 token 上限、思考强度、图片或工具参数可能超出接口支持范围；不会自动降档，请单项测试能力"
        429 -> "请求限流或额度不足（HTTP 429），请稍后重试并检查额度"
        504 -> "提供商网关超时（HTTP 504）；客户端延长不能突破网关限制，请手动重试"
        in 500..599 -> "提供商暂时不可用（HTTP $code），请稍后重试"
        else -> "请求未成功（HTTP $code），请检查提供商配置"
    }
    private fun readBounded(body: ResponseBody, limit: Long): String {
        val source = body.source(); val buffer = okio.Buffer(); var total = 0L
        while (true) { val n = source.read(buffer, 8192); if (n < 0) break; total += n; if (total > limit) throw ProviderFailure("响应超过安全大小限制") }
        return buffer.readUtf8()
    }
    private fun parseObject(value: String): JsonObject {
        var depth = 0; var nodes = 0; var quoted = false; var escaped = false
        value.forEach { c ->
            if (quoted) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false }
            else when(c) { '"' -> quoted = true; '{', '[' -> { depth++; nodes++; require(depth <= 48 && nodes <= 100_000) { "响应结构超过安全上限" } }; '}', ']' -> depth-- }
        }
        return codec.parseToJsonElement(value).jsonObject
    }
    private fun readJsonReply(body: ResponseBody, protocol: Protocol, onDelta: (String) -> Unit): ModelReply {
        val output = VisibleOutput(onDelta)
        try {
            var count = 0L
            val limited = object : java.io.FilterInputStream(body.byteStream()) {
                override fun read(): Int { val n = `in`.read(); if (n >= 0) checkBytes(1); return n }
                override fun read(b: ByteArray, off: Int, len: Int): Int { val n = `in`.read(b, off, len); if (n > 0) checkBytes(n); return n }
                private fun checkBytes(n: Int) { count += n; if (count > OutputPolicy.WIRE_BYTES) throw ProviderFailure("响应达到64 MiB传输安全上限；已保留可见部分，内容不完整") }
            }
            val root = StreamingJson(limited.reader(Charsets.UTF_8).buffered(), protocol, output::append).read()
            val reply = decodeReply(root, protocol)
            OutputPolicy.requireText(reply.text)
            require(reply.calls.size <= 8 && reply.calls.all { it.arguments.length <= 16000 }) { "工具输出超过预算" }
            return reply
        } finally { output.flush() }
    }
    private fun decodeReply(root: JsonObject, protocol: Protocol): ModelReply {
        if (root["error"]?.let { it !is JsonNull } == true) throw ProviderFailure("提供商返回错误，请检查能力测试结果")
        if (protocol == Protocol.CHAT) {
            val choice = root["choices"]!!.jsonArray.first().jsonObject
            if (choice["finish_reason"]?.jsonPrimitive?.content in setOf("length", "content_filter")) throw ProviderFailure("输出被截断或被服务过滤，请调整输出上限后重试")
            val message = choice["message"]!!.jsonObject
            return ModelReply(message["content"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content.orEmpty(),
                message["tool_calls"]?.jsonArray?.map { node -> val call = node.jsonObject; val f = call["function"]!!.jsonObject
                    ToolCall(call["id"]!!.jsonPrimitive.content, f["name"]!!.jsonPrimitive.content, f["arguments"]!!.jsonPrimitive.content) }.orEmpty())
        }
        if (root["status"]?.jsonPrimitive?.content in setOf("incomplete", "failed", "cancelled")) throw ProviderFailure("模型未完成输出，请调整输出上限或重试")
        val text = StringBuilder(); val calls = mutableListOf<ToolCall>()
        root["output"]?.jsonArray?.forEach { node -> val o = node.jsonObject
            when(o["type"]?.jsonPrimitive?.content) {
                "message" -> o["content"]?.jsonArray?.forEach { c -> c.jsonObject["text"]?.jsonPrimitive?.content?.let(text::append) }
                "function_call" -> calls += ToolCall(o["call_id"]!!.jsonPrimitive.content, o["name"]!!.jsonPrimitive.content, o["arguments"]!!.jsonPrimitive.content)
            }
        }
        if (text.isEmpty() && calls.isEmpty()) throw ProviderFailure("模型没有返回可显示的内容")
        return ModelReply(text.toString(), calls, root["output"]?.jsonArray?.map { it.jsonObject }.orEmpty())
    }
    private fun readStream(body: ResponseBody, protocol: Protocol, onDelta: (String) -> Unit): ModelReply {
        val text = VisibleOutput(onDelta); val pending = linkedMapOf<String, MutableCall>(); var completed = false
        var eventBytes = 0L; val data = StringBuilder()
        var continuation: List<JsonObject> = emptyList()
        fun process(event: String) {
            if (event == "[DONE]") { completed = true; return }
            val o = parseObject(event)
            if (o["error"]?.let { it !is JsonNull } == true || o["type"]?.jsonPrimitive?.content in setOf("error", "response.failed", "response.incomplete")) throw ProviderFailure("流式响应失败或被截断，请重试")
            if (protocol == Protocol.CHAT) {
                o["choices"]?.jsonArray?.forEach { node -> val choice = node.jsonObject
                    val finish = choice["finish_reason"]?.jsonPrimitive?.content
                    if (finish in setOf("stop", "tool_calls")) completed = true
                    val delta = choice["delta"] as? JsonObject ?: JsonObject(emptyMap())
                    delta["content"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let { text.append(it) }
                    if (finish in setOf("length", "content_filter")) throw ProviderFailure("输出被截断或被服务过滤；已保留接收部分，内容不完整")
                    delta["tool_calls"]?.jsonArray?.forEach { tc -> val c = tc.jsonObject
                        val acc = pending.getOrPut(c["index"]!!.jsonPrimitive.content) { MutableCall() }
                        c["id"]?.jsonPrimitive?.content?.let { acc.id = it }
                        c["function"]?.jsonObject?.let { f -> f["name"]?.jsonPrimitive?.content?.let { acc.name += it }; f["arguments"]?.jsonPrimitive?.content?.let { acc.args.append(it) } }
                    }
                }
            } else when(o["type"]?.jsonPrimitive?.content) {
                "response.output_text.delta" -> { text.append(o["delta"]!!.jsonPrimitive.content) }
                "response.output_item.added", "response.output_item.done" -> {
                    val item = o["item"]!!.jsonObject
                    if (item["type"]?.jsonPrimitive?.content == "function_call") {
                        val acc = pending.getOrPut(item["id"]!!.jsonPrimitive.content) { MutableCall() }
                        acc.id = item["call_id"]!!.jsonPrimitive.content; acc.name = item["name"]!!.jsonPrimitive.content
                        if (o["type"]!!.jsonPrimitive.content.endsWith("done")) { acc.args.clear(); acc.args.append(item["arguments"]!!.jsonPrimitive.content) }
                    }
                }
                "response.function_call_arguments.delta" -> pending.getOrPut(o["item_id"]!!.jsonPrimitive.content) { MutableCall() }.args.append(o["delta"]!!.jsonPrimitive.content)
                "response.completed" -> {
                    val final = o["response"]?.jsonObject
                    if (final != null && final["output"] != null) {
                        val reply = decodeReply(final, protocol)
                        continuation = reply.continuation
                        if (text.isEmpty) text.append(reply.text)
                        else if (reply.text != text.value()) throw ProviderFailure("流式正文与最终正文不一致；已保留流式部分，待核验")
                        if (reply.calls.isNotEmpty()) { pending.clear(); reply.calls.forEach { c -> pending[c.id] = MutableCall(c.id, c.name, StringBuilder(c.arguments)) } }
                    }
                    completed = true
                }
            }
            require(pending.size <= 8 && pending.values.all { it.args.length <= 16_000 && it.name.length <= 200 && it.id.length <= 200 }) { "模型输出超过预算" }
        }
        val source = boundedResponseSource(body.source(), OutputPolicy.WIRE_BYTES)
        try {
            while (!source.exhausted()) {
                val line = source.readUtf8LineStrict(OutputPolicy.EVENT_BYTES)
                if (line.isEmpty()) { if (data.isNotEmpty()) { process(data.toString()); data.clear(); eventBytes = 0L } }
                else if (line.startsWith("data:")) {
                    val part = line.removePrefix("data:").trimStart()
                    eventBytes += OutputPolicy.bytes(part) + 1
                    if (eventBytes > OutputPolicy.EVENT_BYTES) throw ProviderFailure("单个流式事件达到32 MiB安全上限；已保留之前内容，内容不完整")
                    if (data.isNotEmpty()) data.append('\n'); data.append(part)
                }
            }
            if (data.isNotEmpty()) process(data.toString())
            if (!completed) throw ProviderFailure("连接中断，收到的内容不完整，请手动重试")
            val calls = pending.values.map { require(it.id.isNotBlank() && it.name.isNotBlank()); ToolCall(it.id, it.name, it.args.toString()) }
            if (text.isEmpty && calls.isEmpty()) throw ProviderFailure("模型没有返回内容")
            return ModelReply(text.value(), calls, continuation)
        } catch (e: java.io.EOFException) {
            throw ProviderFailure("流式事件超过32 MiB或连接中断；已保留接收部分，内容不完整")
        } finally { text.flush() }
    }
    private data class MutableCall(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())
}
