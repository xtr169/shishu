package cn.shishu.study

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import cn.shishu.core.*
import cn.shishu.study.data.KeyVault
import cn.shishu.study.data.StudyRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream

data class AiState(val running: Boolean = false, val status: String = "", val partial: String = "", val error: String = "",
    val itemId: String? = null, val task: TaskKind = TaskKind.HINT, val request: String = "", val variant: Variant? = null, val review: String = "", val memory: Memory? = null)

class AiController(private val repo: StudyRepository, val vault: KeyVault, private val scope: CoroutineScope,
    private val notify: (String) -> Unit) {
    val state = MutableStateFlow(AiState())
    private val api = ProviderApi()
    private var active: Job? = null
    fun cancel() { active?.cancel() }
    private fun launch(task: TaskKind, itemId: String?, request: String, body: suspend () -> Unit) {
        if (active?.isActive == true) { notify("已有任务进行中，请先取消或等待完成"); return }
        state.value = AiState(running = true, status = "正在连接模型", task = task, itemId = itemId, request = request)
        active = scope.launch {
            try { body() } catch (e: CancellationException) { state.value = state.value.copy(status = "已取消，已保存的资料不受影响"); throw e }
            catch (e: Exception) { state.value = state.value.copy(error = safeFailure(e), status = "任务失败，可重试") }
            finally { state.value = state.value.copy(running = false) }
        }
    }
    private fun safeFailure(e: Exception): String = if (e is ProviderFailure || e is IllegalArgumentException || e is IllegalStateException)
        e.message?.take(240) ?: "操作失败" else "处理失败，原始资料已保留；请检查配置或手工整理"

    fun chat(task: TaskKind, itemId: String?, request: String) = launch(task, itemId, request) {
        val s = repo.state.value; val provider = s.provider(task); val key = vault.get(provider.id)
        require(request.isNotBlank()) { "请输入本次学习请求" }
        val images = if (itemId != null && provider.vision) withContext(Dispatchers.IO) { imageData(s, itemId) } else emptyList()
        if (itemId != null && s.item(itemId).text.isBlank() && images.isEmpty()) error("请先填写题干、完成整理，或选用已声明支持图片的辅导模型")
        val responseId = newId()
        repo.change { it.copy(messages = it.messages + Message(itemId = itemId, role = "user", text = request, task = task) +
            Message(id = responseId, itemId = itemId, role = "assistant", text = "", task = task, status = "进行中")) }
        try {
            val result = StudyAgent(api).run(s, task, itemId, request, key,
                { text -> state.value = state.value.copy(partial = text, status = "正在生成，尚未复核") },
                { status -> state.value = state.value.copy(status = status) }, images)
            repo.change { it.copy(messages = it.messages.map { message -> if (message.id == responseId) message.copy(text = result.text,
                citations = result.citations, status = "完成") else message }) }
            state.value = state.value.copy(status = if (task == TaskKind.SEARCH) "检索完成 · ${result.toolCount} 次工具调用" else result.audit.label, partial = "")
        } catch (e: Exception) {
            withContext(NonCancellable) { repo.change { it.copy(messages = it.messages.map { message -> if (message.id == responseId)
                message.copy(text = state.value.partial.take(80_000).ifBlank { "未收到完整回应，可重试" },
                    status = if (e is CancellationException) "已取消 · 内容不完整" else "失败 · 内容不完整") else message }) } }
            state.value = state.value.copy(partial = ""); throw e
        }
    }
    fun organize(jobId: String) {
        val initial = repo.state.value.jobs.first { it.id == jobId }
        launch(TaskKind.ORGANIZE, initial.itemId, "整理资料") {
            repo.change { it.copy(jobs = it.jobs.map { job -> if (job.id == jobId) job.copy(state = JobState.RUNNING, attempts = job.attempts + 1, error = "", updatedAt = now()) else job }) }
            try {
                val s = repo.state.value; val item = s.item(initial.itemId); val p = s.provider(TaskKind.ORGANIZE)
                val images = withContext(Dispatchers.IO) { imageData(s, item.id) }
                val result = api.complete(p, vault.get(p.id), Prompts.forTask(TaskKind.ORGANIZE), listOf(Turn("user",
                    codec.encodeToString(item.forContext()) + "\n图片角色依次为：" + s.links.filter { it.itemId == item.id }.distinctBy { it.mediaId }.joinToString { it.role.name }, images)))
                val proposal = StructuredOutput.organization(result.text)
                repo.change { it.copy(jobs = it.jobs.map { job -> if (job.id == jobId) job.copy(state = JobState.SUCCEEDED,
                    proposal = codec.encodeToString(proposal), updatedAt = now()) else job }) }
                state.value = state.value.copy(status = "整理完成，等待你预览和校正")
            } catch (e: Exception) {
                withContext(NonCancellable) { repo.change { it.copy(jobs = it.jobs.map { job -> if (job.id == jobId) job.copy(
                    state = if (e is CancellationException) JobState.CANCELLED else JobState.FAILED,
                    error = if (e is CancellationException) "已取消，原图仍保留" else safeFailure(e), updatedAt = now()) else job }) } }
                throw e
            }
        }
    }
    private fun imageData(s: Snapshot, itemId: String): List<String> {
        val media = s.links.filter { it.itemId == itemId }.distinctBy { it.mediaId }
        require(media.size <= 8) { "单次模型整理最多 8 张图，可先手动拆分；原图均已保存" }
        return media.map { link ->
            val file = requireNotNull(repo.mediaFile(link.mediaId)) { "原图文件缺失，请从备份恢复" }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
            val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })) { "图片无法读取" }
            val output = ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output); bitmap.recycle()
            require(output.size() <= 3 * 1024 * 1024) { "发送的图片过大，请手动拆分" }
            "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        }
    }
    fun models(p: Provider, keyOverride: String? = null, callback: (List<String>) -> Unit) = launch(TaskKind.CHECK, null, "获取模型列表") {
        val result = api.models(p, keyOverride?.takeIf { it.isNotBlank() } ?: vault.get(p.id)); callback(result)
        state.value = state.value.copy(status = "取得 ${result.size} 个模型 ID；图片/工具/思考能力仍需单独测试")
    }
    fun test(p: Provider, capability: String) = launch(TaskKind.CHECK, null, "测试 $capability") {
        val candidate = p.copy(stream = false, outputTokens = maxOf(128, p.outputTokens.coerceAtMost(512)),
            effort = if (capability == "思考强度") p.effort else "")
        val image = if (capability == "图片") withContext(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
            val out = ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); bitmap.recycle()
            listOf("data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
        } else emptyList()
        try {
            if (capability == "思考强度") require(p.effort.isNotEmpty()) { "请先选定一个思考档位" }
            val tool = if (capability == "工具") listOf(ToolExecutor.specs.first()) else emptyList()
            val reply = api.complete(candidate, vault.get(p.id), "能力测试，只回答本次请求。", listOf(Turn("user",
                when(capability) { "图片" -> "图片是什么颜色？"; "工具" -> "请调用 search_items，query 为 测试，不要自行回答。"; else -> "只回答：连接成功" }, image)), tool)
            if (capability == "工具") require(reply.calls.any { it.name == "search_items" }) { "请求被接受，但没有返回工具调用；能力未证实" }
            val status = "$capability：接口已接受${if (capability == "工具") "且返回工具调用" else "，返回：${reply.text.take(80)}"}；仅此测试，不代表数学正确"
            recordCapability(p.id, status); state.value = state.value.copy(status = status)
        } catch (e: Exception) { if (e !is CancellationException) recordCapability(p.id, "$capability：测试失败 · ${safeFailure(e)}"); throw e }
    }
    private suspend fun recordCapability(id: String, report: String) = repo.change { it.copy(providers = it.providers.map { p ->
        if (p.id == id) p.copy(capabilityReport = (p.capabilityReport + "\n" + report).takeLast(2000)) else p }) }
    fun variant(itemId: String) = launch(TaskKind.VARIANT, itemId, "生成变式") {
        val s = repo.state.value; val p = s.provider(TaskKind.VARIANT)
        val result = api.complete(p, vault.get(p.id), Prompts.forTask(TaskKind.VARIANT), listOf(Turn("user", codec.encodeToString(s.item(itemId).forContext()))))
        val variant = StructuredOutput.variant(result.text)
        state.value = state.value.copy(variant = variant, status = "变式已生成，正在独立复核")
        val checkProvider = s.provider(TaskKind.CHECK)
        val check = api.complete(checkProvider, vault.get(checkProvider.id), Prompts.forTask(TaskKind.CHECK), listOf(Turn("user", codec.encodeToString(variant))))
        state.value = state.value.copy(review = check.text.take(6000), status = "模型复核完成，仍待人工核验；确认后可保存")
    }
    fun summary(since: Long, count: Int, until: Long = now()) = launch(TaskKind.SUMMARY, null, "学习总结") {
        require(count in 1..24 && since <= until) { "事件上限需为 1–24，起始日期不得晚于结束日期" }
        val s = repo.state.value; val events = ReviewPlanner.evidenceSummary(s, since, count, until).map { it.copy(detail = it.detail.take(600)) }
        require(events.isNotEmpty()) { "此范围内没有可用学习事件；记录一次实际尝试后再总结" }
        val p = s.provider(TaskKind.SUMMARY)
        val result = api.complete(p, vault.get(p.id), Prompts.forTask(TaskKind.SUMMARY), listOf(Turn("user", "时间范围（Unix 毫秒）：$since..$until；仅依据以下 ${events.size} 条事件：\n" + codec.encodeToString(events)))) { text -> state.value = state.value.copy(partial = text) }
        val allowed = events.map { it.itemId }.toSet()
        require(Regex("\\[题目:([a-f0-9-]{36})]").findAll(result.text).all { it.groupValues[1] in allowed }) { "总结引用无有效证据，请重试" }
        repo.change { it.copy(messages = it.messages + Message(role = "assistant", text = result.text, task = TaskKind.SUMMARY, citations = allowed.toList())) }
        state.value = state.value.copy(partial = "", status = "总结已保存，可查看原始事件核对")
    }
    fun memory(itemId: String) = launch(TaskKind.MEMORY, itemId, "提出记忆候选") {
        val s = repo.state.value
        require(s.preferences.memoryEnabled) { "请先在设置中开启个性化记忆" }
        val events = s.events.filter { it.itemId == itemId && !it.excluded && it.id !in s.preferences.suppressedEventIds }.takeLast(8).map { it.copy(detail = it.detail.take(800)) }
        require(events.isNotEmpty()) { "此题没有可用学习事件，不能生成记忆判断" }
        val p = s.provider(TaskKind.MEMORY)
        val result = api.complete(p, vault.get(p.id), Prompts.forTask(TaskKind.MEMORY), listOf(Turn("user", codec.encodeToString(events))))
        val candidate = StructuredOutput.memory(result.text, repo.state.value)
        require(candidate.itemId == itemId) { "模型候选引用了其他题目，已拒绝" }
        state.value = state.value.copy(memory = candidate, status = "记忆候选已校验来源，等待确认")
    }
}
