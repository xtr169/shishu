package cn.shishu.study

import android.graphics.Bitmap
import android.util.Base64
import cn.shishu.core.*
import cn.shishu.study.data.KeyVault
import cn.shishu.study.data.StudyRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream

data class AiState(val running: Boolean = false, val status: String = "", val partial: String = "", val error: String = "",
    val itemId: String? = null, val task: TaskKind = TaskKind.HINT, val request: String = "", val variant: Variant? = null, val review: String = "", val memory: Memory? = null, val taskId: String? = null)

class AiController(private val repo: StudyRepository, val vault: KeyVault, private val scope: CoroutineScope,
    private val scheduler: cn.shishu.study.background.TaskScheduler,
    private val notify: (String) -> Unit) {
    val state = MutableStateFlow(AiState())
    private val api = ProviderApi()
    private var active: Job? = null
    fun cancel() {
        if (active?.isActive == true) active?.cancel()
        else state.value.taskId?.let { id -> scope.launch { scheduler.stop(id) } }
    }
    init { scope.launch { repo.state.collect { s ->
        if (active?.isActive == true) return@collect
        val task = s.tasks.filter { it.kind != TaskKind.ORGANIZE }.maxByOrNull { it.updatedAt } ?: return@collect
        val message = s.messages.find { it.id == task.responseId }
        state.value = AiState(running = task.status in TaskQueue.runnable + TaskStatus.RUNNING, status = "${task.status.displayName()} · ${task.stage.displayName()}",
            partial = if (task.status == TaskStatus.RUNNING) message?.text.orEmpty() else "", error = task.error,
            itemId = task.itemId, task = task.kind, request = task.request, taskId = task.id,
            variant = if (task.kind == TaskKind.VARIANT && task.artifact.isNotBlank() && TaskQueue.validInput(s, task)) runCatching { StructuredOutput.variant(task.artifact) }.getOrNull() else null,
            review = task.checkArtifact,
            memory = if (task.kind == TaskKind.MEMORY && task.artifact.isNotBlank() && TaskQueue.validInput(s, task)) runCatching { StructuredOutput.memory(task.artifact, s) }.getOrNull() else null)
    } } }
    private fun submit(kind: TaskKind, itemId: String?, request: String = "") = scope.launch {
        try { repo.change { TaskQueue.enqueue(it, kind, itemId, request) }; notify("任务已保存，可在后台任务中查看") }
        catch (e: Exception) { notify(safeFailure(e)) }
    }
    fun chat(task: TaskKind, itemId: String?, request: String) = submit(task, itemId, request)
    fun organize(jobId: String) { repo.state.value.jobs.find { it.id == jobId }?.let { submit(TaskKind.ORGANIZE, it.itemId) } }
    fun analyze(itemId: String) = submit(TaskKind.ORGANIZE, itemId)
    fun variant(itemId: String) = submit(TaskKind.VARIANT, itemId)
    fun memory(itemId: String) = submit(TaskKind.MEMORY, itemId)
    fun summary(since: Long, count: Int, until: Long = now()) = submit(TaskKind.SUMMARY, null, "$since,$count,$until")
    fun consumed(kind: TaskKind, itemId: String?) = scope.launch { val id = state.value.taskId; repo.change { s -> s.copy(tasks = s.tasks.map {
        if (it.id == id && it.kind == kind && it.itemId == itemId && it.status == TaskStatus.COMPLETED) it.copy(artifact = "", checkArtifact = "") else it }) } }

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
}
