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

class StudyViewModel(app: Application) : AndroidViewModel(app) {
    val repo = (app as StudyApplication).repository
    val state = repo.state
    private val mutableLoading = MutableStateFlow(true)
    val loading = mutableLoading.asStateFlow()
    val notice = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val ai = AiController(repo, KeyVault(app), viewModelScope) { notice.value = it }
    init { viewModelScope.launch { try { repo.initialize() } catch (e: Exception) { notice.value = "本地资料加载失败，请勿覆盖恢复：${e.message?.take(160)}" } finally { mutableLoading.value = false } } }

    fun action(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { notice.value = e.message?.take(250) ?: "操作失败，请重试" }
    }
    fun save(item: Item, done: () -> Unit) = action { repo.change { it.saveItem(item) }; notice.value = "已保存到本机"; done() }
    fun images(uris: List<Uri>, itemId: String? = null, done: (String) -> Unit) = action {
        busy.value = true
        try { done(repo.addImages(uris, itemId)); notice.value = "原图已保存；可在详情中整理" } finally { busy.value = false }
    }
    fun preferences(transform: (Preferences) -> Preferences) = action { repo.change { it.copy(preferences = transform(it.preferences)) } }
}
