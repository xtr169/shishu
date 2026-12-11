package cn.shishu.study.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.shishu.core.*
import cn.shishu.study.StudyApplication
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicReference

class StudyWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as StudyApplication
        try { app.initialized.await() } catch (_: Exception) { return Result.failure() }
        val repo = app.repository; val id = inputData.getString("taskId") ?: return Result.failure()
        if (!app.scheduler.serial.tryLock()) return Result.retry()
        return try { run stage@ {
            val before = repo.state.value.tasks.firstOrNull { it.id == id } ?: return@stage Result.success()
            if (before.stage.name != inputData.getString("stage") || before.generation != inputData.getInt("generation", 0) || before.status !in TaskQueue.runnable)
                return@stage Result.success()
            val lease = newId()
            var execution = repo.state.value
            // Capture the exact claim snapshot atomically: edits during a run affect the next run.
            repo.change { TaskQueue.claim(it, id, lease, expectedGeneration = before.generation, expectedStage = before.stage).also { claimed -> execution = claimed } }
            if (!TaskQueue.owns(repo.state.value, id, lease)) {
                return@stage if (repo.state.value.tasks.any { it.id == id && it.generation == before.generation && it.stage == before.stage && it.status in TaskQueue.runnable }) Result.retry() else Result.success()
            }
            try {
                val task = execution.tasks.first { it.id == id }
                if (task.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK)) {
                    try { setForeground(TaskNotifications.foreground(applicationContext, task)) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { throw IllegalStateException("系统暂不允许前台执行；任务已保留，请打开应用后在后台任务页重试") }
                }
                // One network phase per Worker. Completed phases persist before the next unique work is enqueued.
                withTimeout(RequestPolicy.stageMillis(execution, task)) {
                    when(task.stage) {
                        TaskStage.REQUEST -> request(app, execution, task, lease)
                        TaskStage.CHECK -> {
                            val p = execution.provider(TaskKind.CHECK)
                            require(task.artifact.length <= OutputPolicy.CONTEXT_CHARS) { "已保存生成结果；全文超出独立复核80000字符输入预算，请人工核验。不会重新生成。" }
                            val response = receive(app, task, lease) { delta, _ ->
                                ProviderApi().complete(p, app.vault.get(p.id), Prompts.forTask(TaskKind.CHECK), listOf(Turn("user", task.artifact)), onDelta = delta)
                            }
                            repo.change { TaskResults.saveStage(it, id, lease, response.text, TaskStage.APPLY, check = true) }
                        }
                        TaskStage.RESULT_SAVED, TaskStage.APPLY -> repo.change { TaskResults.finish(it, id, lease) }
                        TaskStage.DONE -> Unit
                    }
                }
                Result.success()
            } catch (e: CancellationException) {
                withContext(NonCancellable) { repo.change { TaskQueue.fail(it, id, lease, "系统中断或请求超时 · 已保存接收部分，内容不完整；请手动重试（可能再次计费）", false) } }
                if (e is TimeoutCancellationException) Result.failure() else throw e
            } catch (e: Exception) {
                val message = when(e) {
                    is kotlinx.serialization.SerializationException -> "模型响应格式不完整或不符合约定；原始资料已保留"
                    is ProviderFailure, is IllegalArgumentException, is IllegalStateException -> e.message?.take(240) ?: "任务失败"
                    else -> "处理失败，原始资料与已完成阶段已保留"
                }
                val retryable = e is ProviderFailure && Regex("网络连接失败|HTTP 429|HTTP 5[0-9]{2}").containsMatchIn(message)
                repo.change { TaskQueue.fail(it, id, lease, message, retryable) }
                if (repo.state.value.tasks.any { it.id == id && it.status == TaskStatus.INTERRUPTED }) Result.retry() else Result.failure()
            }
        } } finally { app.scheduler.serial.unlock() }
    }
    private suspend fun request(app: StudyApplication, s: Snapshot, task: StudyTask, lease: String) = coroutineScope {
        val repo = app.repository; val p = s.provider(task.kind); val key = app.vault.get(p.id)
        val api = ProviderApi()
        val artifact = receive(app, task, lease) { delta, status ->
            when(task.kind) {
                TaskKind.KNOWLEDGE -> KnowledgeRequests.run(s, task, api, key, delta)
                TaskKind.REVIEW -> {
                    val images = withContext(Dispatchers.IO) { TaskImages.imageData(repo, s, requireNotNull(task.itemId)) }
                    ReviewRequest.run(s, task, api, key, images, delta)
                }
                TaskKind.ORGANIZE -> {
                    val item = s.item(requireNotNull(task.itemId))
                    val images = withContext(Dispatchers.IO) { TaskImages.imageData(repo, s, item.id) }
                    AnalysisPipeline.request(s, task, api, key, images, delta) {
                        repo.authorizeDispatch(task.id, lease, p, key, task)
                    }
                }
                TaskKind.VARIANT -> {
                    val reply = api.complete(p, key, Prompts.forTask(TaskKind.VARIANT), listOf(Turn("user", codec.encodeToString(s.item(requireNotNull(task.itemId)).forContext()))), onDelta = delta)
                    codec.encodeToString(StructuredOutput.variant(reply.text))
                }
                TaskKind.MEMORY -> {
                    require(s.preferences.memoryEnabled) { "个性化记忆已关闭" }
                    val events = s.evidenceEvents().filter { it.itemId == task.itemId }.takeLast(8).map { it.copy(detail = it.detail.take(800)) }
                    require(events.isNotEmpty()) { "没有可用事件，不能生成记忆判断" }
                    val reply = api.complete(p, key, Prompts.forTask(TaskKind.MEMORY), listOf(Turn("user", codec.encodeToString(events))), onDelta = delta)
                    val memory = StructuredOutput.memory(reply.text, s); require(memory.itemId == task.itemId)
                    codec.encodeToString(MemoryProposal(memory.itemId, memory.text, memory.eventIds))
                }
                TaskKind.SUMMARY -> {
                    require(s.preferences.memoryEnabled) { "个性化记忆已关闭，不读取跨题证据" }
                    val params = task.request.split(','); require(params.size == 3)
                    val since = params[0].toLong(); val count = params[1].toInt(); val until = params[2].toLong()
                    require(count in 1..24 && since <= until)
                    val events = ReviewPlanner.evidenceSummary(s, since, count, until).map { it.copy(detail = it.detail.take(600)) }
                    require(events.isNotEmpty()) { "此范围内没有学习事件" }
                    val reply = api.complete(p, key, Prompts.forTask(TaskKind.SUMMARY), listOf(Turn("user", codec.encodeToString(events))), onDelta = delta)
                    val ids = events.map { it.itemId }.distinct()
                    require(Regex("\\[题目:([a-f0-9-]{36})]").findAll(reply.text).all { it.groupValues[1] in ids }) { "总结包含无证据引用" }
                    codec.encodeToString(SavedAnswer(reply.text, ids))
                }
                else -> {
                    val images = if (task.itemId != null && p.vision) withContext(Dispatchers.IO) { TaskImages.imageData(repo, s, requireNotNull(task.itemId)) } else emptyList()
                    if (task.itemId != null) require(s.item(requireNotNull(task.itemId)).text.isNotBlank() || images.isNotEmpty()) { "请先整理题干或配置支持图片的辅导模型" }
                    val reply = StudyAgent(api).run(s, task.kind, task.itemId, task.request, key, delta, status, images)
                    codec.encodeToString(SavedAnswer(reply.text, reply.citations, reply.audit.label))
                }
            }
        }
        repo.change { TaskResults.saveStage(it, task.id, lease, artifact, if (task.kind == TaskKind.VARIANT) TaskStage.CHECK else TaskStage.APPLY) }
    }
    private suspend fun <T> receive(app: StudyApplication, task: StudyTask, lease: String,
        block: suspend ((String) -> Unit, (String) -> Unit) -> T): T = coroutineScope {
        val repo = app.repository; val latest = AtomicReference(""); val phase = AtomicReference("")
        var saved = ""
        val persist = launch(Dispatchers.IO) {
            var lastSave = 0L; var lastPhase = ""
            while (isActive) {
                delay(OutputPolicy.CHECKPOINT_SMALL_MS)
                val value = latest.get(); val detail = phase.get(); val clock = android.os.SystemClock.elapsedRealtime()
                val interval = if (value.length < 80_000) OutputPolicy.CHECKPOINT_SMALL_MS else OutputPolicy.CHECKPOINT_LARGE_MS
                if (value != saved && value.isNotBlank() && clock - lastSave >= interval) {
                    repo.change { TaskQueue.partial(it, task.id, lease, value) }; saved = value; lastSave = clock
                }
                if (detail != lastPhase && detail.isNotBlank()) { repo.change { TaskQueue.progress(it, task.id, lease, detail) }; lastPhase = detail }
            }
        }
        try { block({ latest.set(it) }, { phase.set(it) }) }
        finally {
            withContext(NonCancellable) {
                persist.cancelAndJoin()
                val value = latest.get()
                if (value.isNotBlank() && value != saved) repo.change { TaskQueue.partial(it, task.id, lease, value) }
            }
        }
    }
}
