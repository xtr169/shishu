package cn.shishu.study

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cn.shishu.core.*
import cn.shishu.study.data.KeyVault
import cn.shishu.study.ui.EditorPages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.*

class StudyViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as StudyApplication
    val repo = application.repository
    val scheduler = application.scheduler
    val notificationIds = application.notificationIds
    val state = repo.state
    private val projector = LibraryProjector()
    val library = state.map { projector.update(it) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryProjector().update(Snapshot()))
    private val treeProjector = KnowledgeTreeProjector()
    val knowledgeTree = state.map {treeProjector.update(it)}.distinctUntilChanged().flowOn(Dispatchers.Default)
        .stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),KnowledgeTreeIndex(emptyList()))
    private val masteryProjector = MasteryProjector()
    private val masteryIndex = state.map { masteryProjector.update(it) }.distinctUntilChanged().flowOn(Dispatchers.Default)
    val mastery = combine(masteryIndex, flow { while(true) { emit(now()); kotlinx.coroutines.delay(60_000) } }) { index, time -> index.at(time) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    private val mutableLoading = MutableStateFlow(true)
    val loading = mutableLoading.asStateFlow()
    val notice = application.notices
    val busy = MutableStateFlow(false)
    val ai = application.ai
    val draft = MutableStateFlow<Item?>(null)
    internal val editorPages = EditorPages()
    private var captureEdit = 0L
    private val captureCommands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    init {
        application.scope.launch {
            for (command in captureCommands) withContext(Dispatchers.Main.immediate) {
                try { command() } catch (e: CancellationException) { throw e }
                catch (e: Exception) { notice.value = e.message?.take(250) ?: "保存失败，草稿保留，请重试" }
            }
        }
    }
    fun captureAction(block: suspend () -> Unit) { check(captureCommands.trySend(block).isSuccess) }
    override fun onCleared() {
        editorPages.retain(emptyList())
        captureCommands.close()
        super.onCleared()
    }
    fun openReview(itemId: String, taskId: String?, analysisId: String?, done: (String) -> Unit) = captureAction {
        repo.change { Dialogues.open(it, itemId, taskId, analysisId) }
        val d = repo.state.value.dialogues.last { (it.itemId == itemId || it.targets.any { t -> t.itemId == itemId }) &&
            (taskId == null || it.sourceTaskId == taskId) && (analysisId == null || it.targets.any { t -> t.analysisId == analysisId }) }
        done(d.id)
    }
    fun selectImportCollection(collection: ItemCollection) = captureAction {
        repo.change { it.copy(preferences = it.preferences.copy(importCollection = collection)) }
    }
    fun beginCapture(id: String? = null, done: (String) -> Unit) = captureAction {
        val item = id?.let { repo.state.value.item(it) } ?: repo.newCaptureItem()
        repo.change { Captures.begin(it, item) }
        draft.value = repo.state.value.item(item.id); done(item.id)
    }
    fun editDraft(id: String, session: String, settled: (Boolean) -> Unit = {}, canPersist: () -> Boolean = { true },
        matches: (Item) -> Boolean = { true }, update: (Item) -> Item) {
        if (Captures.active(state.value, id)?.id != session) { settled(false); return }
        val preview = draft.value?.takeIf { it.id == id } ?: state.value.item(id)
        val next = update(preview)
        val serial = ++captureEdit
        draft.value = next
        captureAction {
            var saved = false
            try {
                if (!canPersist()) return@captureAction
                repo.change { current ->
                    require(Captures.active(current, id)?.id == session) { "收录已结束，请重新进入编辑" }
                    val latest = current.item(id)
                    require(matches(latest)) { "本机原文已变化，未覆盖；请核对草稿。" }
                    current.saveItem(update(latest))
                }
                saved = true
            } finally {
                if (serial == captureEdit && draft.value?.id == id) draft.value = state.value.items.find { it.id == id }
                settled(saved)
            }
        }
    }
    fun finishCapture(id: String, done: () -> Unit) = captureAction {
        repo.change { current ->
            require(current.pendingImages.none { it.itemId == id } && current.links.none { it.itemId==id && it.choice==ImageChoice.UNCONFIRMED }) { "请先确认每张图的范围" }; Captures.finish(current,id)
        }
        if(repo.state.value.items.none { it.id==id }) notice.value="没有题图或正文，未创建资料"
        draft.value = null; done()
    }
    init { viewModelScope.launch { try { application.initialized.await() } catch (e: Exception) { notice.value = "本地资料加载失败，请勿覆盖恢复：${e.message?.take(160)}" } finally { mutableLoading.value = false } } }

    fun action(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { notice.value = e.message?.take(250) ?: "操作失败，请重试" }
    }

    fun leaveCapture(id: String, done: () -> Unit) = captureAction {
        repo.change { Captures.leave(it,id) }; draft.value = null; done()
    }
    fun images(uris: List<Uri>, ticket: ImportTicket, failed: () -> Unit, done: (String) -> Unit) = captureAction {
        busy.value = true
        try { val id = repo.addImages(uris, ticket); if (draft.value?.id != id) draft.value = state.value.item(id); done(id); notice.value = "原图已保存，请逐张确认识别范围；收录结束前不会联网" }
        catch (failure: Exception) { failed(); throw failure } finally { busy.value = false }
    }
    fun preferences(transform: (Preferences) -> Preferences) = action { repo.change { it.copy(preferences = transform(it.preferences)) } }
}
