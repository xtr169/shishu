package cn.shishu.study.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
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
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.shishu.core.*
import cn.shishu.study.StudyViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun StudyApp(vm: StudyViewModel) {
    val snapshot by vm.state.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("home") }
    var itemId by rememberSaveable { mutableStateOf<String?>(null) }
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
    val navigateBack: () -> Unit = { page = when { page in listOf("memory", "data") -> "settings"; page in listOf("edit", "chat") && itemId != null -> "detail"; else -> tab }; editorDirty = false }
    val back: () -> Unit = { if (page == "edit" && editorDirty) discard = true else navigateBack() }
    BackHandler(page !in listOf("home", "library", "review")) { back() }
    LaunchedEffect(notice) { notice?.let { snack.showSnackbar(it); vm.notice.value = null } }
    StudyTheme(snapshot.preferences) {
        val reduced = LocalReduceMotion.current
        Scaffold(containerColor = MaterialTheme.colorScheme.background,
            topBar = { TopAppBar(title = { Text(when(page) { "home" -> "拾数"; "library" -> "我的题库"; "review" -> "此刻复习"; "detail" -> "学习资料"; "edit" -> "编辑资料"; "chat" -> "学习助手"; "memory" -> "学习记忆"; "data" -> "数据与备份"; else -> "设置" }) },
                navigationIcon = { if (page !in listOf("home", "library", "review")) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { IconButton({ page = "settings" }, enabled = page != "edit") { Icon(Icons.Default.Settings, "设置") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)) },
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = { if (page in listOf("home", "library", "review")) NavigationBar {
                listOf(Triple("home", "首页", Icons.Default.Home), Triple("library", "题库", Icons.Default.CollectionsBookmark), Triple("review", "复习", Icons.Default.AutoStories)).forEach { (route, label, icon) ->
                    NavigationBarItem(selected = page == route, onClick = { page = route; tab = route }, icon = { Icon(icon, label) }, label = { Text(label) })
                }
            } }) { padding ->
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (loading) { Page { Text("正在读取本地资料…") } }
                else AnimatedContent(targetState = page, transitionSpec = {
                    fadeIn(tween(if (reduced) 0 else 180)) togetherWith fadeOut(tween(if (reduced) 0 else 150))
                }, label = "页面切换") { route ->
                    when(route) {
                        "home" -> HomeScreen(snapshot, open, { itemId = null; page = "edit" }, pick, take, { itemId = null; page = "chat" })
                        "library" -> LibraryScreen(snapshot, open, { itemId = null; page = "edit" })
                        "detail" -> snapshot.items.find { it.id == itemId }?.let { item -> DetailScreen(vm, snapshot, item, open,
                            { page = "edit" }, pick, take, { page = tab }) {
                                TutoringPanel(vm, snapshot, item) { page = "chat" }
                                VariantPanel(vm, item, open)
                            } } ?: Page { EmptyState("资料不存在", "资料可能已删除，请返回题库。") }
                        "edit" -> EditorScreen(snapshot.items.find { it.id == itemId }, snapshot, { item -> vm.save(item) { editorDirty = false; open(item.id) } }, { editorDirty = it })
                        "review" -> ReviewScreen(vm, snapshot, open)
                        "chat" -> ChatScreen(vm, snapshot, itemId, open)
                        "settings" -> SettingsScreen(vm, snapshot, { page = "memory" }, { page = "data" })
                        "memory" -> MemoryScreen(vm, snapshot, open)
                        "data" -> DataScreen(vm, snapshot) { page = "home"; tab = "home"; itemId = null }
                    }
                }
            }
            }
        }
        if (discard) Confirm("放弃尚未保存的编辑？", "已保存的原图和资料会保留，本次未保存的文字变更将丢弃。", { discard = false }) { discard = false; navigateBack() }
    }
}

@Composable private fun HomeScreen(s: Snapshot, open: (String) -> Unit, add: () -> Unit, pick: () -> Unit, camera: () -> Unit, assistant: () -> Unit) {
    Page {
        Text("把思路，一点点拾起来", style = MaterialTheme.typography.headlineSmall)
        Text("先收好资料，再按你的节奏学习。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        SheetCard("收录题目与课堂笔记") {
            Button(pick, Modifier.fillMaxWidth()) { Icon(Icons.Default.AddPhotoAlternate, null); Spacer(Modifier.width(8.dp)); Text("从相册收题 · 可选多图") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(camera, Modifier.weight(1f)) { Text("拍照") }
                OutlinedButton(add, Modifier.weight(1f)) { Text("手工记录") }
            }
            Text("离线保存原图，答案默认隐藏。", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(assistant, Modifier.fillMaxWidth()) { Text("全局助手 · 找题与学习讨论") }
        Text("继续学习", style = MaterialTheme.typography.titleLarge)
        if (s.items.none { !it.archived }) EmptyState("这里还很安静", "收录第一道题或一份课堂笔记。未配置模型也可以整理、查找和编辑。")
        s.search().take(5).forEach { ItemCard(it, s) { open(it.id) } }
    }
}
