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
        val task = s.tasks.filter { it.kind !in setOf(TaskKind.ORGANIZE, TaskKind.REVIEW) }.maxByOrNull { it.updatedAt } ?: return@collect
        val message = s.messages.find { it.id == task.responseId }
        state.value = AiState(running = task.status in TaskQueue.runnable + TaskStatus.RUNNING, status = "${task.status.displayName()} · ${task.stage.displayName()}",
            partial = if (task.status == TaskStatus.RUNNING) message?.text.orEmpty() else "", error = task.error,
            itemId = task.itemId, task = task.kind, request = task.request, taskId = task.id,
            variant = if (task.kind == TaskKind.VARIANT && task.artifact.isNotBlank() && TaskQueue.validInput(s, task)) runCatching { StructuredOutput.variant(task.artifact) }.getOrNull() else null,
            review = task.checkArtifact,
            memory = if (task.kind == TaskKind.MEMORY && task.artifact.isNotBlank() && TaskQueue.validInput(s, task)) runCatching { StructuredOutput.memory(task.artifact, s) }.getOrNull() else null)
    } } }
    private fun submit(kind: TaskKind, itemId: String?, request: String = "", queued: ((Boolean) -> Unit)? = null) = scope.launch {
        val saved = try { repo.change { TaskQueue.enqueue(it, kind, itemId, request) }; notify("任务已保存，可在后台任务中查看"); true }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { notify(safeFailure(e)); false }
        if (queued != null) withContext(Dispatchers.Main.immediate) { queued(saved) }
    }
    fun chat(task: TaskKind, itemId: String?, request: String, queued: ((Boolean) -> Unit)? = null) = submit(task, itemId, request, queued)
    fun variant(itemId: String) = submit(TaskKind.VARIANT, itemId)
    fun memory(itemId: String) = submit(TaskKind.MEMORY, itemId)
    fun summary(since: Long, count: Int, until: Long = now()) = submit(TaskKind.SUMMARY, null, "$since,$count,$until")
    fun consumed(kind: TaskKind, itemId: String?) = scope.launch { val id = state.value.taskId; repo.change { s -> s.copy(tasks = s.tasks.map {
        if (it.id == id && it.kind == kind && it.itemId == itemId && it.status == TaskStatus.COMPLETED) it.copy(artifact = "", checkArtifact = "") else it }) } }

    private fun safeFailure(e: Exception): String = if (e is ProviderFailure || e is IllegalArgumentException || e is IllegalStateException)
        e.message?.take(240) ?: "操作失败" else "处理失败，原始资料已保留；请检查配置或手工整理"

    suspend fun models(p: Provider, keyOverride: String): ModelCatalog =
        api.models(p, keyOverride.ifBlank { vault.get(p.id) })

    suspend fun test(p: Provider, keyOverride: String, capability: String): CapabilityEvidence {
        val candidate = RequestPolicy.testProvider(p)
        return try {
            if (capability == "思考强度") require(p.effort.isNotEmpty()) { "请先选择思考强度；不指定表示不发送此参数" }
            val image = if (capability == "图片") withContext(Dispatchers.Default) {
                val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
                val out = ByteArrayOutputStream(); bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); bitmap.recycle()
                listOf("data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            } else emptyList()
            val tool = if (capability == "工具") listOf(ToolExecutor.specs.first()) else emptyList()
            val reply = api.complete(candidate, keyOverride.ifBlank { vault.get(p.id) }, "能力测试，只回答本次请求。", listOf(Turn("user",
                when(capability) { "图片" -> "图片是什么颜色？"; "工具" -> "请调用 search_items，query 为 测试。"; else -> "只回答：好" }, image)), tool)
            if (capability == "工具") require(reply.calls.any { it.name == "search_items" }) { "接口接受请求但未返回工具调用，工具能力未确认" }
            CapabilityEvidence(CapabilityConfig.of(p), capability, CapabilityStatus.ACCEPTED,
                "本次接口接受此参数${if (capability == "工具") "并返回工具调用" else ""}；不证明中转内部执行了该强度，也不保证数学正确。")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            CapabilityEvidence(CapabilityConfig.of(p), capability,
                if (e is ProviderFailure && e.httpCode in setOf(400, 422)) CapabilityStatus.REJECTED else CapabilityStatus.UNCONFIRMED,
                safeFailure(e))
        }
    }
}
