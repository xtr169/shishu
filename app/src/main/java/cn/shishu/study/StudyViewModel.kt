package cn.shishu.study

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.shishu.core.*
import cn.shishu.study.data.KeyVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*

class StudyViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as StudyApplication
    val repo = application.repository
    val scheduler = application.scheduler
    val openTasks = application.openTasks
    val state = repo.state
    private val projector = LibraryProjector()
    val library = state.map { projector.update(it) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryProjector().update(Snapshot()))
    private val mutableLoading = MutableStateFlow(true)
    val loading = mutableLoading.asStateFlow()
    val notice = application.notices
    val busy = MutableStateFlow(false)
    val ai = application.ai
    init { viewModelScope.launch { try { application.initialized.await() } catch (e: Exception) { notice.value = "本地资料加载失败，请勿覆盖恢复：${e.message?.take(160)}" } finally { mutableLoading.value = false } } }

    fun action(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { notice.value = e.message?.take(250) ?: "操作失败，请重试" }
    }
    fun save(item: Item, done: () -> Unit) = action { repo.change { it.saveItem(item) }; notice.value = "已保存到本机"; done() }
    fun images(uris: List<Uri>, itemId: String? = null, done: (String) -> Unit) = action {
        busy.value = true
        try { done(repo.addImages(uris, itemId)); notice.value = if (state.value.preferences.autoAnalysis) "原图已保存，分析已加入后台队列" else "原图已保存；自动分析尚未开启" } finally { busy.value = false }
    }
    fun preferences(transform: (Preferences) -> Preferences) = action { repo.change { it.copy(preferences = transform(it.preferences)) } }
}
