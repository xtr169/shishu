package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.RoundedCornerShape
import coil.compose.AsyncImage
import java.io.File
import cn.shishu.core.*

fun LearningState.label() = when(this) { LearningState.UNASSESSED -> "尚未评估"; LearningState.STUCK -> "仍有卡点"; LearningState.UNDERSTOOD -> "自述已理解"; LearningState.VERIFIED -> "自述独立做对" }
fun ItemKind.label() = if (this == ItemKind.NOTE) "课堂笔记" else "题目"
val LocalLibrary = compositionLocalOf { LibraryProjector().update(Snapshot()) }
@Composable fun <T> backgroundValue(initial: T, vararg keys: Any?, compute: () -> T): T {
    val state = remember { mutableStateOf(initial) }
    LaunchedEffect(*keys) { state.value = withContext(Dispatchers.Default) { compute() } }
    return state.value
}
@Composable fun LazyPage(content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}
fun LazyListScope.block(key: String, content: @Composable ColumnScope.() -> Unit) {
    item(key = key, contentType = key) { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}
@Composable fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}
@Composable fun SheetCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium); content()
        }
    }
}
@Composable fun Field(value: String, label: String, change: (String) -> Unit, minLines: Int = 1) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = minLines, maxLines = maxOf(minLines, 12))
}
@Composable fun EmptyState(title: String, description: String) {
    SheetCard(title) { Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable fun Choices(values: List<String>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value -> FilterChip(selected == value, { onSelect(value) }, label = { Text(value) }) }
    }
}
@Composable fun Confirm(title: String, text: String, dismiss: () -> Unit, accept: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = accept) { Text("确认") } }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
fun ItemCollection.label() = when(this) { ItemCollection.WRONG -> "错题"; ItemCollection.CLASSROOM -> "课堂重点"; ItemCollection.NOTE -> "笔记"; ItemCollection.SAVED -> "收藏" }
fun TopicState.label() = when(this) { TopicState.INSUFFICIENT -> "证据不足"; TopicState.CONSOLIDATE -> "需要巩固"; TopicState.IMPROVING -> "正在改善"; TopicState.REPEATEDLY_VERIFIED -> "已多次独立验证" }
fun EvidenceOrigin.label() = when(this) { EvidenceOrigin.SELF_REPORT -> "用户自述"; EvidenceOrigin.AI_INFERENCE -> "AI 推断"; EvidenceOrigin.OBSERVED -> "直接观察"; EvidenceOrigin.USER_CORRECTION -> "用户修订"; EvidenceOrigin.LEGACY -> "旧版记录" }
fun TaskStatus.label() = displayName()
fun TaskStage.label() = displayName()
fun ErrorCategory.label() = when(this) { ErrorCategory.CONCEPT -> "概念与条件"; ErrorCategory.METHOD -> "方法选择"; ErrorCategory.REASONING -> "推理 / 分类遗漏"; ErrorCategory.CALCULATION -> "计算"; ErrorCategory.READING -> "审题与表达" }

@Composable fun SmallTag(text: String, accent: Boolean = false) {
    Surface(color = if (accent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp)) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium,
            color = if (accent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable fun ItemCard(item: Item, open: () -> Unit) {
    val context = LocalContext.current
    val projection = LocalLibrary.current
    val row = projection.index.rows[item.id]
    val media = row?.thumbnail
    Card(onClick = open, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title.ifBlank { "未命名资料" }, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    Text(item.text.ifBlank { "原图已保存，等待整理题干" }.take(150), maxLines = 3,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (media != null) AsyncImage(File(context.filesDir, "media/${media.file}"), "资料缩略图",
                    Modifier.size(width = 68.dp, height = 88.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallTag(item.collection.label(), true)
                row?.points.orEmpty().take(2).forEach { SmallTag(it.name) }
            }
            val task = projection.tasks[item.id]
            val analysis = row?.analysis
            val status = when {
                item.id in projection.drafts -> "资料已保存 · 待完成收录"
                task != null && task.status != TaskStatus.COMPLETED -> task.status.label()
                analysis?.errors?.isEmpty() == true && item.collection == ItemCollection.WRONG -> "补充过程后可分析错因"
                analysis != null -> "已整理 · 错因可核对"
                item.generated -> "AI 生成 · ${item.verification}"
                item.needsCheck -> "原图待核验"
                else -> (row?.state ?: LearningState.UNASSESSED).label()
            }
            Text("${item.source} · $status", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        }
    }
}
@Composable fun ExpandSection(title: String, subtitle: String = "", content: @Composable ColumnScope.() -> Unit) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall) }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (expanded) "收起" else "展开")
            }
            androidx.compose.animation.AnimatedVisibility(expanded,
                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(if (LocalReduceMotion.current) 0 else 180)),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (LocalReduceMotion.current) 0 else 150))) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }
}
