package cn.shishu.study

import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import cn.shishu.study.data.StudyRepository
import cn.shishu.study.ui.StudyApp

class StudyApplication : Application() {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val repository by lazy { StudyRepository(this) }
    val vault by lazy { cn.shishu.study.data.KeyVault(this) }
    val notificationIds = kotlinx.coroutines.flow.MutableStateFlow(emptyList<String>())
    val notices = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val scheduler by lazy { cn.shishu.study.background.TaskScheduler(this, repository, scope) }
    val ai by lazy { AiController(repository, vault, scope, scheduler) { notices.value = it } }
    lateinit var initialized: kotlinx.coroutines.Deferred<Unit>; private set
    override fun onCreate() {
        super.onCreate()
        initialized = scope.async { repository.initialize(); scheduler.start() }
    }
}

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent); route(intent)
    }
    private fun route(intent: android.content.Intent) {
        val id = intent.getStringExtra("localTaskId") ?: return
        if (id.matches(Regex("[a-f0-9-]{36}"))) (application as StudyApplication).notificationIds.update { (it + id).distinct() }
        intent.removeExtra("localTaskId")
    }
    private val model: StudyViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        route(intent)
        setContent { StudyApp(model) }
    }
}
