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
    var knowledgeId by rememberSaveable { mutableStateOf<String?>(null) }
    val openTasks by vm.openTasks.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf("home") }
    var editorDirty by remember { mutableStateOf(false) }; var discard by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    val context = LocalContext.current
    val open: (String) -> Unit = { itemId = it; page = "detail" }
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { uris ->
        if (uris.isNotEmpty()) vm.images(uris, if (page == "detail") itemId else null, open)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = capturePath
        if (ok && path != null) vm.images(listOf(Uri.fromFile(File(path))), if (page == "detail") itemId else null) { id -> File(path).delete(); open(id) }
        else path?.let { File(it).delete() }
        capturePath = null
    }
    val pick: () -> Unit = { images.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val take: () -> Unit = {
        val file = File(context.filesDir, "capture/${newId()}.jpg").apply { parentFile?.mkdirs() }
        capturePath = file.path
        try { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file)) }
        catch (_: Exception) { vm.notice.value = "没有可用相机，请使用系统选图"; capturePath = null }
    }
    val navigateBack: () -> Unit = { page = when { page in listOf("memory", "data", "tasks") -> "settings"; page == "knowledgeDetail" -> "knowledge"; page in listOf("edit", "chat") && itemId != null -> "detail"; else -> tab }; editorDirty = false }
    val back: () -> Unit = { if (page == "edit" && editorDirty) discard = true else navigateBack() }
    LaunchedEffect(openTasks) { if (openTasks) { page = "tasks"; vm.openTasks.value = false } }
    BackHandler(page !in listOf("home", "library", "knowledge", "review")) { back() }
    LaunchedEffect(notice) { notice?.let { snack.showSnackbar(it); vm.notice.value = null } }
    CompositionLocalProvider(LocalLibrary provides projection) { StudyTheme(snapshot.preferences) {
        val reduced = LocalReduceMotion.current
        Scaffold(containerColor = MaterialTheme.colorScheme.background,
            topBar = { TopAppBar(title = { Text(when(page) { "home" -> "拾数"; "library" -> "我的题库"; "review" -> "此刻复习"; "knowledge" -> "知识地图"; "knowledgeDetail" -> "知识详情"; "tasks" -> "后台任务"; "detail" -> "学习资料"; "edit" -> "编辑资料"; "chat" -> "学习助手"; "memory" -> "学习记忆"; "data" -> "数据与备份"; else -> "设置" }) },
                navigationIcon = { if (page !in listOf("home", "library", "knowledge", "review")) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { IconButton({ page = "tasks" }, enabled = page != "edit") { Icon(Icons.Outlined.CloudSync, "后台任务") }; IconButton({ page = "settings" }, enabled = page != "edit") { Icon(Icons.Default.Settings, "设置") } },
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
                        "home" -> HomeScreen(snapshot, open, { itemId = null; page = "edit" }, pick, take, { itemId = null; page = "chat" },
                            { collection -> vm.preferences { it.copy(importCollection = collection) } }, { knowledgeId = it; page = "knowledgeDetail" })
                        "library" -> LibraryScreen(snapshot, open, { itemId = null; page = "edit" })
                        "knowledge" -> KnowledgeScreen(vm, snapshot) { knowledgeId = it; page = "knowledgeDetail" }
                        "knowledgeDetail" -> snapshot.knowledgePoints.find { it.id == knowledgeId }?.let { KnowledgeDetail(vm, snapshot, it, open) }
                        "tasks" -> TaskScreen(vm, snapshot, open)
                        "detail" -> snapshot.items.find { it.id == itemId }?.let { item -> DetailScreen(vm, snapshot, item, open,
                            { page = "edit" }, pick, take, { page = tab }, { knowledgeId = it; page = "knowledgeDetail" }, { page = "tasks" }, { page = "chat" }) {
                                TutoringPanel(vm, snapshot, item) { page = "chat" }
                                VariantPanel(vm, item, open)
                            } } ?: Page { EmptyState("资料不存在", "资料可能已删除，请返回题库。") }
                        "edit" -> EditorScreen(snapshot.items.find { it.id == itemId }, snapshot, { item -> vm.save(item) { editorDirty = false; open(item.id) } }, { editorDirty = it })
                        "review" -> ReviewScreen(vm, snapshot, open)
                        "chat" -> ChatScreen(vm, snapshot, itemId, open)
                        "settings" -> SettingsScreen(vm, snapshot, { page = "memory" }, { page = "data" }, { page = "tasks" })
                        "memory" -> MemoryScreen(vm, snapshot, open)
                        "data" -> DataScreen(vm, snapshot) { page = "home"; tab = "home"; itemId = null }
                    }
                }
            }
            }
        }
        if (discard) Confirm("放弃尚未保存的编辑？", "已保存的原图和资料会保留，本次未保存的文字变更将丢弃。", { discard = false }) { discard = false; navigateBack() }
    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun HomeScreen(s: Snapshot, open: (String) -> Unit, add: () -> Unit, pick: () -> Unit, camera: () -> Unit,
    assistant: () -> Unit, collection: (ItemCollection) -> Unit, topic: (String) -> Unit) {
    val index = LocalLibrary.current.index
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
        val weak = index.assessments.values.filter { it.state == TopicState.CONSOLIDATE }.take(3)
        if (weak.isNotEmpty()) {
            block("weak-title") { Text("值得再巩固", style = MaterialTheme.typography.titleLarge) }
            items(weak, key = { "topic:" + it.knowledgeId }, contentType = { "topic" }) { a ->
                val point = index.points.getValue(a.knowledgeId)
                Card(onClick = { topic(point.id) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(point.name, style = MaterialTheme.typography.titleMedium)
                        Text("${a.sampleCount} 道题的证据 · 查看判断依据 →", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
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
