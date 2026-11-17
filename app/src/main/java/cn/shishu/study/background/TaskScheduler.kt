package cn.shishu.study.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.work.*
import cn.shishu.core.*
import cn.shishu.study.StudyApplication
import cn.shishu.study.data.StudyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.TimeUnit

/** Application-owned coordinator. Observers and Activity lifetimes do not own execution. */
class TaskScheduler(private val context: Context, private val repo: StudyRepository, private val scope: CoroutineScope) {
    val serial = Mutex()
    private val manager by lazy { WorkManager.getInstance(context) }
    fun start() {
        scope.launch {
            repo.refreshTasks()
            var previousIds = emptySet<String>()
            repo.state.collect { s ->
                val ids = s.tasks.map { it.id }.toSet()
                (previousIds - ids).forEach { manager.cancelAllWorkByTag(tag(it)) }
                previousIds = ids
                s.tasks.forEach { task ->
                    if (task.status in setOf(TaskStatus.CANCELLED, TaskStatus.PAUSED, TaskStatus.STALE, TaskStatus.WAITING_CAPTURE)) manager.cancelAllWorkByTag(tag(task.id))
                }
                // Only the head is scheduled: queued workers do not spend ten minutes waiting on a lock.
                if (s.tasks.none { it.status == TaskStatus.RUNNING }) {
                    s.tasks.filter { it.status in TaskQueue.runnable && !Captures.blocked(s, it.itemId) }.minWithOrNull(compareBy<StudyTask> { it.nextAttemptAt }.thenBy { it.createdAt })?.let(::enqueue)
                }
            }
        }
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        network.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { repo.refreshTasks() } }
            override fun onLost(network: Network) { scope.launch { repo.refreshTasks() } }
        })
    }
    private fun enqueue(task: StudyTask) {
        val network = task.stage in setOf(TaskStage.REQUEST, TaskStage.CHECK)
        val request = OneTimeWorkRequestBuilder<StudyWorker>()
            .setInputData(workDataOf("taskId" to task.id, "stage" to task.stage.name, "generation" to task.generation))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (network) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInitialDelay((task.nextAttemptAt - now()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .addTag(tag(task.id)).build()
        manager.enqueueUniqueWork("study:${task.id}:${task.generation}:${task.stage}", ExistingWorkPolicy.KEEP, request)
    }
    suspend fun stop(id: String, pause: Boolean = false) {
        repo.change { TaskQueue.stop(it, id, pause) }
        manager.cancelAllWorkByTag(tag(id))
    }
    companion object { fun tag(id: String) = "study-task:$id" }
}

class CancelTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getStringExtra("taskId") ?: return
        if (!id.matches(Regex("[a-f0-9-]{36}"))) return
        val pending = goAsync(); val app = context.applicationContext as StudyApplication
        app.scope.launch {
            try { app.initialized.await(); app.scheduler.stop(id) } finally { pending.finish() }
        }
    }
    companion object { const val ACTION = "cn.shishu.study.CANCEL_TASK" }
}
