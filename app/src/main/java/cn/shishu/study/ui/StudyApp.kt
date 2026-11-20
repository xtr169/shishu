package cn.shishu.study.ui

import android.net.Uri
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun StudyApp(vm: StudyViewModel) {
    val projection by vm.library.collectAsStateWithLifecycle()
    val snapshot by vm.state.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("home") }
    var itemId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialogueId by rememberSaveable { mutableStateOf<String?>(null) }
    var managementItem by rememberSaveable {mutableStateOf<String?>(null)}
    var managementRoot by rememberSaveable {mutableStateOf<String?>(null)}
    var managementProposal by rememberSaveable {mutableStateOf<String?>(null)}
    var knowledgeId by rememberSaveable { mutableStateOf<String?>(null) }
    val openTasks by vm.openTasks.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("home") }
    var cropId by rememberSaveable { mutableStateOf<String?>(null) }
    var captureTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val snack = remember { SnackbarHostState() }
    val context = LocalContext.current
    val edit: (String?) -> Unit = { id -> vm.beginCapture(id) { target -> itemId = target; page = "capture" } }
    val open: (String) -> Unit = { id ->
        if (Captures.blocked(vm.state.value, id)) edit(id) else { itemId = id; page = "detail" }
    }
    val afterImport: (String) -> Unit = { id ->
        itemId = id
        cropId = vm.state.value.pendingImages.firstOrNull { it.itemId == id && it.state == PendingImageState.CROP }?.id
        page = if (cropId == null) "capture" else "crop"
    }
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris ->
        if (uris.isNotEmpty()) vm.images(uris, captureTarget, afterImport)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = capturePath
        if (ok && path != null) vm.images(listOf(Uri.fromFile(File(path))), captureTarget) { id ->
            if (vm.state.value.pendingImages.none { it.sourceUri == Uri.fromFile(File(path)).toString() }) File(path).delete()
            afterImport(id)
        } else path?.let { File(it).delete() }
        capturePath = null
    }
    fun prepareCapture(launch: () -> Unit) {
        if (page in listOf("capture", "crop") && itemId != null && Captures.active(vm.state.value, itemId!!) != null) {
            captureTarget = itemId; launch()
        } else vm.beginCapture(if (page == "detail") itemId else null) { id -> itemId = id; captureTarget = id; page = "capture"; launch() }
    }
    val pick: () -> Unit = { prepareCapture { images.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
    val take: () -> Unit = { prepareCapture {
        val file = File(context.filesDir, "capture/${newId()}.jpg").apply { parentFile?.mkdirs() }
        capturePath = file.path
        try { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file)) }
        catch (_: Exception) { vm.notice.value = "没有可用相机，请使用系统选图"; capturePath = null }
    } }
    val finish: () -> Unit = { itemId?.let { id -> vm.finishCapture(id) { page = if (vm.state.value.items.any { it.id == id } && !Captures.blocked(vm.state.value, id)) "detail" else tab } } }
    val back: () -> Unit = {
        when(page) {
            "crop" -> page = "capture"
            "capture" -> finish()
            else -> page = when { page in listOf("memory", "data", "tasks") -> "settings"; page in listOf("knowledgeDetail","knowledgeManage") -> "knowledge"; page in listOf("chat", "dialogue") && itemId != null -> "detail"; else -> tab }
        }
    }
    LaunchedEffect(openTasks) { if (openTasks) { if (page !in listOf("capture", "crop")) page = "tasks"; vm.openTasks.value = false } }
    BackHandler(page !in listOf("home", "library", "knowledge", "review")) { back() }
    LaunchedEffect(notice) { notice?.let { snack.showSnackbar(it); vm.notice.value = null } }
    val mastery by vm.mastery.collectAsStateWithLifecycle()
    val knowledgeTree by vm.knowledgeTree.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalKnowledgeManager provides { material, root, proposal ->
        managementItem=material;managementRoot=root;managementProposal=proposal;page="knowledgeManage"
    }, LocalKnowledgeTree provides knowledgeTree, LocalMastery provides mastery, LocalLibrary provides projection, LocalOpenReview provides { target, task, analysis ->
        vm.openReview(target, task, analysis) { id -> dialogueId = id; itemId = target; page = "dialogue" }
    }) { StudyTheme(snapshot.preferences) {
        val reduced = LocalReduceMotion.current
        Scaffold(containerColor = MaterialTheme.colorScheme.background,
            topBar = { TopAppBar(title = { Text(when(page) { "home" -> "拾数"; "library" -> "我的题库"; "review" -> "此刻复习"; "knowledge" -> "知识地图"; "knowledgeDetail" -> "知识详情"; "knowledgeManage" -> "AI 知识整理"; "tasks" -> "后台任务"; "detail" -> "学习资料"; "capture" -> "收录草稿"; "crop" -> "裁剪图片"; "chat" -> "学习助手"; "dialogue" -> "和AI核对"; "memory" -> "学习记忆"; "data" -> "数据与备份"; else -> "设置" }) },
                navigationIcon = { if (page !in listOf("home", "library", "knowledge", "review")) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { IconButton({ page = "tasks" }, enabled = page !in listOf("capture", "crop")) { Icon(Icons.Outlined.CloudSync, "后台任务") }; IconButton({ page = "settings" }, enabled = page !in listOf("capture", "crop")) { Icon(Icons.Default.Settings, "设置") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = { if (page in listOf("home", "library", "knowledge", "review")) NavigationBar {
                listOf(Triple("home", "首页", Icons.Default.Home), Triple("library", "题库", Icons.Default.CollectionsBookmark), Triple("knowledge", "知识", Icons.Outlined.AccountTree), Triple("review", "复习", Icons.Default.AutoStories)).forEach { (route, label, icon) ->
                    NavigationBarItem(selected = page == route, onClick = { page = route; tab = route }, icon = { Icon(icon, label) }, label = { Text(label) })
                }
            } }) { padding ->
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (loading) { Page { Text("正在读取本地资料…") } }
                else AnimatedContent(targetState = page, transitionSpec = {
                    (fadeIn(tween(if (reduced) 0 else 220)) + slideInHorizontally(tween(if (reduced) 0 else 220)) { it / 16 }) togetherWith (fadeOut(tween(if (reduced) 0 else 150)) + slideOutHorizontally(tween(if (reduced) 0 else 180)) { -it / 20 })
                }, label = "页面切换") { route ->
                    when(route) {
                        "home" -> HomeScreen(snapshot, open, { edit(null) }, pick, take, { itemId = null; page = "chat" },
                            { collection -> vm.preferences { it.copy(importCollection = collection) } }, { knowledgeId = it; page = "knowledgeDetail" })
                        "library" -> LibraryScreen(snapshot, open, { edit(null) })
                        "knowledge" -> KnowledgeScreen(vm, snapshot) { knowledgeId = it; page = "knowledgeDetail" }
                        "knowledgeManage" -> KnowledgeManagement(vm,snapshot,managementItem,managementRoot,managementProposal,open)
                        "knowledgeDetail" -> snapshot.knowledgePoints.find { it.id == knowledgeId }?.let { KnowledgeDetail(vm, snapshot, it, open) { target -> knowledgeId = target } }
                        "tasks" -> TaskScreen(vm, snapshot, open)
                        "detail" -> snapshot.items.find { it.id == itemId }?.let { item -> DetailScreen(vm, snapshot, item, open,
                            { edit(item.id) }, pick, take, { page = tab }, { knowledgeId = it; page = "knowledgeDetail" }, { page = "tasks" }, { page = "chat" }) {
                                TutoringPanel(vm, snapshot, item) { page = "chat" }
                                VariantPanel(vm, item, open)
                            } } ?: Page { EmptyState("资料不存在", "资料可能已删除，请返回题库。") }
                        "capture" -> itemId?.let { id -> CaptureScreen(vm, snapshot, id, pick, take, finish) { cropId = it; page = "crop" } }
                        "crop" -> snapshot.pendingImages.find { it.id == cropId }?.let { pending -> key(pending.id) { CropScreen(vm, pending) {
                            val next = vm.state.value.pendingImages.firstOrNull { it.itemId == itemId && it.id != pending.id && it.state == PendingImageState.CROP }
                            if (next != null && vm.state.value.pendingImages.none { it.id == pending.id }) { cropId = next.id; page = "crop" } else page = "capture"
                        } } } ?: Page { Text("图片处理已完成，返回收录页查看。"); TextButton({ page = "capture" }) { Text("返回收录") } }

                        "review" -> ReviewScreen(vm, snapshot, open)
                        "dialogue" -> dialogueId?.let { ReviewScreen(vm, snapshot, it, open) }
                        "chat" -> ChatScreen(vm, snapshot, itemId, open)
                        "settings" -> SettingsScreen(vm, snapshot, { page = "memory" }, { page = "data" }, { page = "tasks" })
                        "memory" -> MemoryScreen(vm, snapshot, open)
                        "data" -> DataScreen(vm, snapshot) { page = "home"; tab = "home"; itemId = null }
                    }
                }
            }
            }
        }

    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun HomeScreen(s: Snapshot, open: (String) -> Unit, add: () -> Unit, pick: () -> Unit, camera: () -> Unit,
    assistant: () -> Unit, collection: (ItemCollection) -> Unit, topic: (String) -> Unit) {
    val index = LocalLibrary.current.index
    val mastery = LocalMastery.current
    LazyPage {
        block("capture") {
        Text("把思路，一点点拾起来", style = MaterialTheme.typography.headlineMedium)
        Text("今天，从一道值得再想的题开始。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(onClick = camera, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Outlined.PhotoCamera, "拍照收题", Modifier.size(36.dp))
                Text("拾起一道题", style = MaterialTheme.typography.headlineSmall)
                Text("拍照收录  →", style = MaterialTheme.typography.titleMedium)
                Text("先存原图，再慢慢理清思路", style = MaterialTheme.typography.bodySmall)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(pick) { Icon(Icons.Outlined.PhotoLibrary, null); Spacer(Modifier.width(8.dp)); Text("相册收题") }
            OutlinedButton(add) { Icon(Icons.Outlined.EditNote, null); Spacer(Modifier.width(8.dp)); Text("文字记录") }
            TextButton(assistant) { Text("学习助手") }
        }
        Column {
            Text("本次收录到", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Choices(ItemCollection.entries.map { it.label() }, s.preferences.importCollection.label()) { label -> collection(ItemCollection.entries.first { it.label() == label }) }
        }
        }
        val weak = mastery.values.filter { it.unresolved > 0 || (it.score?.let { score -> score < 50 } == true) }.take(3)
        if (weak.isNotEmpty()) {
            block("weak-title") { Text("值得再巩固", style = MaterialTheme.typography.titleLarge) }
            items(weak, key = { "topic:" + it.methodId }, contentType = { "topic" }) { a ->
                val point = index.points.getValue(a.methodId)
                Card(onClick = { topic(point.id) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(point.name, style = MaterialTheme.typography.titleMedium)
                        Text("${a.score?.let { "掌握估计 $it" } ?: "证据不足"} · ${a.unresolved} 道卡点题 · 查看来源 →", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (s.captures.any { it.state != CaptureState.CLOSED }) block("drafts") {
            Text("还有 ${s.captures.count { it.state != CaptureState.CLOSED }} 份收录草稿待完成，点开资料继续。", color = MaterialTheme.colorScheme.tertiary)
        }
        block("recent-title") { Text("最近学习", style = MaterialTheme.typography.titleLarge) }
        if (s.items.none { !it.archived }) block("empty") { EmptyState("留住第一次思考", "拍下一道错题、一份课堂重点或笔记。没有网络，也能先收好。") }
        items(index.sortedRows.take(5), key = { it.item.id }, contentType = { "item" }) { ItemCard(it.item) { open(it.item.id) } }
    }
}

// Synthetic previews only. They never enter the repository or a real user's library.
@Preview(name = "首页 · 浅色", showBackground = true, widthDp = 390, heightDp = 900)
@Composable private fun HomeLightPreview() { StudyTheme(Preferences(theme = "light")) { HomeScreen(Snapshot(), {}, {}, {}, {}, {}, {}, {}) } }
@Preview(name = "首页 · 暗色大字", showBackground = true, widthDp = 360, heightDp = 900, fontScale = 1.3f)
@Composable private fun HomeDarkPreview() { StudyTheme(Preferences(theme = "dark", motion = "reduce")) { HomeScreen(Snapshot(), {}, {}, {}, {}, {}, {}, {}) } }
