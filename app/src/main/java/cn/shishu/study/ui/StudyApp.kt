package cn.shishu.study.ui

import android.net.Uri
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.*
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import java.io.File

val LocalStudyOpen = staticCompositionLocalOf<(Place, String?) -> Unit> { { _, _ -> } }
private class ReaderVisit(val path: List<Address>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun StudyApp(vm: StudyViewModel) {
    val projection by vm.library.collectAsStateWithLifecycle()
    val snapshot by vm.state.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val incoming by vm.notificationIds.collectAsStateWithLifecycle()
    val mastery by vm.mastery.collectAsStateWithLifecycle()
    val knowledgeTree by vm.knowledgeTree.collectAsStateWithLifecycle()
    val saver = remember { Saver<StudyNavState,String>(save = { codec.encodeToString(it) }, restore = { codec.decodeFromString(it) }) }
    var nav by rememberSaveable(stateSaver = saver) { mutableStateOf(StudyNavState()) }
    val path = listOf(Address(nav.root)) + nav.stack
    val visit = remember(path) { ReaderVisit(path) }
    val readerBudget = remember { ReaderBudget() }
    SideEffect { vm.editorPages.retain(path) }
    val holder = rememberSaveableStateHolder(); val snack = remember { SnackbarHostState() }
    val context = LocalContext.current; val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val go: (Place,String?) -> Unit = { place,id -> nav = nav.push(place,id) }
    val open: (String) -> Unit = { go(Place.ITEM,it) }; val topic: (String) -> Unit = { go(Place.NODE,it) }
    var opening by remember { mutableStateOf(false) }
    val edit: (String?) -> Unit = { id -> if(!opening && nav.ticket==null) { opening=true; vm.beginCapture(id) { target -> opening=false;nav = nav.push(Place.CAPTURE,target) } } }
    fun temp(ticket: ImportTicket) = File(context.filesDir,"capture/${ticket.token}.jpg")
    fun cancelImport(ticket: ImportTicket) {
        if (ticket.camera && vm.state.value.pendingImages.none { it.sourceUri == Uri.fromFile(temp(ticket)).toString() }) temp(ticket).delete()
        if (ticket.fromEditor) nav = nav.imported(ticket.token,null,true)
        else vm.leaveCapture(ticket.itemId) { nav = nav.imported(ticket.token,null,true) }
    }
    fun accept(ticket: ImportTicket, uris: List<Uri>) {
        if (uris.isEmpty()) cancelImport(ticket) else vm.images(uris,ticket,{ nav = nav.imported(ticket.token,null,false) }) { id ->
            if (ticket.camera && vm.state.value.pendingImages.none { it.sourceUri == uris.single().toString() }) temp(ticket).delete()
            val pending = vm.state.value.pendingImages.firstOrNull { it.itemId == id && it.state == PendingImageState.CROP }
            nav = nav.imported(ticket.token,pending?.id,false)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris -> nav.ticket?.takeUnless { it.camera }?.let { accept(it,uris) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> nav.ticket?.takeIf { it.camera }?.let { accept(it,if(ok) listOf(Uri.fromFile(temp(it))) else emptyList()) } }
    fun launchImport(useCamera: Boolean) {
        if (opening || nav.ticket != null) return
        val from = nav.current; val fromEditor = from.place == Place.CAPTURE; opening = true
        vm.beginCapture(from.id.takeIf { from.place in setOf(Place.CAPTURE,Place.ITEM) }) { id ->
            opening = false
            val session = requireNotNull(Captures.active(vm.state.value,id)); val ticket = ImportTicket(newId(),session.id,id,useCamera,fromEditor)
            nav = nav.launch(ticket)
            try { if(useCamera) { val file=temp(ticket);file.parentFile?.mkdirs();camera.launch(FileProvider.getUriForFile(context,"${context.packageName}.files",file)) }
                else picker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: Exception) { cancelImport(ticket); vm.notice.value = if(useCamera) "没有可用相机，可从相册选择" else "系统选图不可用" }
        }
    }
    val take: () -> Unit = { launchImport(true) }; val pick: () -> Unit = { launchImport(false) }
    fun mayLeaveEditor(group: EditorGroup): Boolean {
        if (listOf(Address(nav.root)) + nav.stack != path) return false
        if (group.allowSavedDeparture()) return true
        vm.notice.value = "草稿还未写入，请先处理编辑框的提示再返回。"; return false
    }
    val back: () -> Unit = {
        when { imeVisible -> keyboard?.hide(); nav.drawer -> nav = nav.menu(false); nav.ticket != null -> Unit
            nav.current.place == Place.CAPTURE -> { val group = vm.editorPages.at(path).group
                vm.leaveCapture(requireNotNull(nav.current.id), { mayLeaveEditor(group) }) { nav = nav.endCapture(null,false) } }
            nav.current.place == Place.DIALOGUE -> { val group = vm.editorPages.at(path).group
                if (group.saved) nav = nav.back() else vm.captureAction { if (mayLeaveEditor(group)) nav = nav.back() } }
            else -> nav = nav.back() }
    }
    BackHandler(nav.drawer || nav.stack.isNotEmpty() || nav.root != Place.HOME) { back() }
    LaunchedEffect(incoming) { incoming.forEach { id -> nav = nav.notifyTask(id) }; vm.notificationIds.update { it - incoming.toSet() } }
    LaunchedEffect(nav.protected,nav.notices,loading) { if(!loading && !nav.protected && !nav.deferred && nav.notices.isNotEmpty()) nav = nav.openNotice(snapshot) }
    LaunchedEffect(notice) { notice?.let { opening = false; snack.showSnackbar(it); if(vm.notice.value == it) vm.notice.value = null } }
    CompositionLocalProvider(LocalStudyOpen provides go, LocalOpenProposal provides { go(Place.PROPOSAL,it) }, LocalKnowledgeTree provides knowledgeTree,
        LocalMastery provides mastery, LocalLibrary provides projection, LocalOpenReview provides { target,task,analysis ->
            vm.openReview(target,task,analysis) { go(Place.DIALOGUE,it) }
        }) { StudyTheme(snapshot.preferences) {
        val reduced = LocalReduceMotion.current
        val drawer = rememberDrawerState(if(nav.drawer) DrawerValue.Open else DrawerValue.Closed) { value ->
            if(value == DrawerValue.Closed) { nav=nav.menu(false); true } else if (!nav.protected && nav.stack.isEmpty()) { nav=nav.menu(true);true } else false
        }
        LaunchedEffect(nav.drawer,reduced) { if(reduced) drawer.snapTo(if(nav.drawer) DrawerValue.Open else DrawerValue.Closed) else if(nav.drawer) drawer.open() else drawer.close() }
        ModalNavigationDrawer(drawerState=drawer,gesturesEnabled=nav.stack.isEmpty() && !nav.protected, drawerContent={
            ModalDrawerSheet(Modifier.widthIn(max=320.dp).verticalScroll(rememberScrollState())) {
                Text("拾数",Modifier.padding(24.dp),style=MaterialTheme.typography.headlineMedium)
                Place.roots.forEachIndexed { index, place ->
                    if(index==4) HorizontalDivider(Modifier.padding(14.dp))
                    NavigationDrawerItem(label={Text(place.label)},selected=nav.root==place,onClick={nav=nav.select(place)},modifier=Modifier.padding(horizontal=12.dp))
                }
            }
        }) {
            Scaffold(topBar={ TopAppBar(title={ Text(if(nav.current.place == Place.HOME) "拾数" else nav.current.place.label) },navigationIcon={
                if(nav.stack.isEmpty()) IconButton({ nav = nav.menu(true) }) { Icon(Icons.Default.Menu,"打开主菜单") }
                else IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回上一页") }
            }) }, snackbarHost={SnackbarHost(snack)}) { padding ->
                Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize(),contentAlignment=Alignment.TopCenter) {
                    Column(Modifier.widthIn(max=900.dp).fillMaxSize()) {
                        if(loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if(nav.notices.isNotEmpty() && !nav.protected && nav.deferred) TextButton({nav=nav.openNotice(snapshot)}) { Text("有一份整理进度 · 查看") }
                        if(loading) Page { Text("正在读取本地资料…") } else AnimatedContent(visit,contentKey={ it.path },transitionSpec={ fadeIn(tween(if(reduced) 0 else 150)) togetherWith fadeOut(tween(if(reduced) 0 else 110)) },label="阅读页面") { displayed ->
                            val entry = displayed.path
                            val route = entry.last()
                            ReaderRoute(displayed, readerBudget, displayed === visit) { EditorRoute(vm.editorPages, entry) { holder.SaveableStateProvider(entry.joinToString("/") { "${it.place}:${it.id.orEmpty()}" }) {
                                val id = route.id
                                when(route.place) {
                                    Place.HOME -> HomeScreen(snapshot,open,edit,pick,take,{go(Place.CHAT,null)})
                                    Place.LIBRARY -> LibraryScreen(snapshot,nav.library,{criteria,days->nav=nav.search(criteria,days)}, {criteria,days,first,offset->nav=nav.anchor(criteria,days,first,offset)},open){edit(null)}
                                    Place.REVIEW -> ReviewScreen(vm,snapshot,open)
                                    Place.KNOWLEDGE -> KnowledgeScreen(vm,snapshot,topic)
                                    Place.NODE -> snapshot.knowledgePoints.find { it.id == id }?.let { KnowledgeDetail(vm,snapshot,it,open,topic) } ?: MissingPage(back)
                                    Place.PROPOSAL,Place.HISTORY -> KnowledgeManagement(vm,snapshot,id,open,back)
                                    Place.PROGRESS -> TaskScreen(vm,snapshot,open,id)
                                    Place.SETTINGS -> SettingsScreen(vm,snapshot,{go(Place.MEMORY,null)},{go(Place.DATA,null)},{go(Place.PROGRESS,null)})
                                    Place.MEMORY -> MemoryScreen(vm,snapshot,open)
                                    Place.DATA -> DataScreen(vm,snapshot){ nav=StudyNavState() }
                                    Place.CHAT -> ChatScreen(vm,snapshot,id,open)
                                    Place.DIALOGUE -> ReviewScreen(vm,snapshot,requireNotNull(id),open)
                                    Place.SOURCE -> snapshot.receipts.find { it.id==id }?.let { receipt -> Page { Text("收录时的原始页 · 只读");SourceImages(snapshot,receipt,true);TextButton({go(Place.RECEIPT,receipt.id)}){Text("查看这次回执")} } } ?: MissingPage(back)
                                    Place.RECEIPT -> ReceiptScreen(vm,snapshot,requireNotNull(id),open)
                                    Place.REVISION -> IntakeRevisionScreen(vm,snapshot,requireNotNull(id),open)
                                    Place.ITEM -> snapshot.items.find { it.id == id }?.let { item -> DetailScreen(vm,snapshot,item,open,{edit(item.id)},pick,take,{nav=nav.back()},topic,{go(Place.PROGRESS,null)},{go(Place.CHAT,item.id)}) {
                                        TutoringPanel(vm,snapshot,item){go(Place.CHAT,item.id)}; VariantPanel(vm,item,open)
                                    } } ?: MissingPage(back)
                                    Place.CAPTURE -> if (id != null && Captures.active(snapshot,id) != null) CaptureScreen(vm,snapshot,id,pick,take,{
                                        vm.finishCapture(id){ nav=nav.endCapture(id,vm.state.value.items.any { it.id==id }) }
                                    }) {go(Place.CROP,it)} else MissingPage { nav=nav.back() }
                                    Place.CROP -> snapshot.pendingImages.find { it.id==id }?.let { pending -> CropScreen(vm,pending) {
                                        nav=nav.back(); if(vm.state.value.pendingImages.none { it.id==id }) vm.state.value.pendingImages.firstOrNull { it.itemId==pending.itemId && it.state==PendingImageState.CROP }?.let { go(Place.CROP,it.id) }
                                    } } ?: MissingPage {nav=nav.back()}
                                    Place.REMOVED -> MissingPage(back)
                                }
                            } } }
                        }
                    }
                }
            }
        }
    } }
}

@Composable private fun MissingPage(back: () -> Unit) { Page { EmptyState("这份资料已移除或已结束","没有新建资料，也没有发送请求。"); TextButton(back){Text("返回来处")} } }

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun HomeScreen(s:Snapshot, open:(String)->Unit, edit:(String?)->Unit, pick:()->Unit, camera:()->Unit, assistant:()->Unit) {
    val library=LocalLibrary.current; val go=LocalStudyOpen.current
    val attention=library.intakes.filterValues { it.attention }.entries.sortedByDescending { library.index.items[it.key]?.updatedAt }
    LazyPage {
        block("capture") {
            Card(onClick=camera,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(26.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primary)) {
                Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) { Icon(Icons.Outlined.PhotoCamera,null,Modifier.size(32.dp));Text("拍题收录",style=MaterialTheme.typography.headlineMedium);Text("框出题目，先把原图收好。") }
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) { OutlinedButton(pick){Text("从相册选")};OutlinedButton({edit(null)}){Text("手写入题／笔记")} }
        }
        if(attention.isNotEmpty())block("attention") { Text("需要你处理",style=MaterialTheme.typography.titleLarge) }
        items(attention.take(5),key={"todo:${it.key}"}) { (id,view) ->
            val item=library.index.items.getValue(id)
            Card(onClick={when(view.action){IntakeAction.EDIT->edit(id); IntakeAction.CHECK->go(Place.RECEIPT,view.receipt?.id); IntakeAction.PROGRESS->go(Place.PROGRESS,view.receipt?.taskId); IntakeAction.DIRECTORY->go(Place.PROPOSAL,view.proposalId); else->open(id) }}) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) { Text(IntakeProjector.title(item),style=MaterialTheme.typography.titleMedium);Text(view.summary);Text(view.caption+" →",color=MaterialTheme.colorScheme.primary) }
            }
        }
        block("recent-title") {Text("最近收录",style=MaterialTheme.typography.titleLarge)}
        if(s.items.none { !it.archived })block("empty"){Text("拍一道题，或先记下课堂笔记。")}
        items(library.recent,key={it.id}) {item->ItemCard(item){open(item.id)} }
        block("assistant"){TextButton(assistant){Text("打开学习助手")}}
    }
}

@Preview(name="首页 · 360dp",showBackground=true,widthDp=360,heightDp=780)
@Composable private fun HomeLightPreview(){StudyTheme(Preferences(theme="light")){HomeScreen(Snapshot(),{},{},{},{},{})}}
@Preview(name="首页 · 暗色大字",showBackground=true,widthDp=360,heightDp=780,fontScale=1.5f)
@Composable private fun HomeDarkPreview(){StudyTheme(Preferences(theme="dark",motion="reduce")){HomeScreen(Snapshot(),{},{},{},{},{})}}
