package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.shishu.core.*

fun LearningState.label() = when(this) { LearningState.UNASSESSED -> "尚未评估"; LearningState.STUCK -> "仍有卡点"; LearningState.UNDERSTOOD -> "自述已理解"; LearningState.VERIFIED -> "独立验证通过" }
fun ItemKind.label() = if (this == ItemKind.NOTE) "课堂笔记" else "题目"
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
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = minLines)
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
@Composable fun ItemCard(item: Item, snapshot: Snapshot, open: () -> Unit) {
    Card(onClick = open, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.title.ifBlank { "未命名资料" }, style = MaterialTheme.typography.titleMedium)
            if (item.text.isNotBlank()) Text(item.text.take(120), maxLines = 3, style = MaterialTheme.typography.bodyMedium)
            Text(listOf(item.kind.label(), item.source, snapshot.learningState(item.id).label()).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            if (item.needsCheck || item.generated) Text(if (item.generated) "AI 生成 · ${item.verification}" else "待核验 · 可对照原图校正", color = MaterialTheme.colorScheme.tertiary)
            if (item.knowledge.isNotEmpty()) Text(item.knowledge.joinToString(" / "), style = MaterialTheme.typography.labelMedium)
        }
    }
}
