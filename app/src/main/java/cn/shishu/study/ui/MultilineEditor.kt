package cn.shishu.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal class EditorBinding(val group: EditorGroup, val draft: EditorDraft, val write: (DraftWrite) -> Unit)

internal fun EditorGroup.bind(id: String, label: String, initial: String, limit: Int,
    write: (DraftWrite) -> Unit = { it.owner.acknowledge(it) }) = EditorBinding(this, field(id, label, initial, limit), write)

private typealias EditorWindow = @Composable (close: () -> Unit, content: @Composable () -> Unit) -> Unit
internal val LocalEditorWindow = staticCompositionLocalOf<EditorWindow> { { close, content ->
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) { content() }
    }
} }

@Composable private fun NativeEditor(binding: EditorBinding, modifier: Modifier, minLines: Int = 1, maxLines: Int = Int.MAX_VALUE) {
    val draft = binding.draft
    key(draft) {
        val token = remember { Any() }
        var focused by remember { mutableStateOf(false) }
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            OutlinedTextField(value = draft.value, onValueChange = { draft.input(token, it, binding.write) },
                modifier = modifier.semantics { contentDescription = draft.label }.onFocusChanged { state ->
                    if (focused && !state.isFocused) draft.blur(token)
                    focused = state.isFocused
                }, singleLine = false, minLines = minLines, maxLines = maxLines)
        }
        DisposableEffect(draft, token) { draft.attach(token); onDispose { draft.detach(token) } }
    }
}

@Composable private fun EditorWarnings(binding: EditorBinding) {
    val draft = binding.draft
    if (draft.notice.isNotEmpty()) Text(draft.notice, color = MaterialTheme.colorScheme.error)
    if (draft.interrupted) {
        Text("输入连接已断开，未定文字尚未写入草稿。")
        TextButton({ draft.resolveInterrupted(true, binding.write) }) { Text("保留未定文字") }
        TextButton({ draft.resolveInterrupted(false, binding.write) }) { Text("撤销未定文字") }
    }
    if (draft.conflict != null) {
        Text("本机原文已变化或写入未完成。当前输入仍在，请选择：")
        TextButton({ draft.resolveExternal(true, binding.write) }, enabled = !draft.interrupted) { Text("保留并写入我的文字") }
        TextButton({ draft.resolveExternal(false, binding.write) }, enabled = !draft.interrupted) { Text("舍弃我的修改，重载本机原文") }
    }
}

@Composable internal fun CompactEditor(binding: EditorBinding, minLines: Int = 1, maxLines: Int = 5,
    actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(binding.draft.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton({ binding.group.expand(binding.draft) }) { Text("展开编辑") }
            actions()
        }
        if (binding.group.expanded !== binding.draft) NativeEditor(binding, Modifier.fillMaxWidth(), minLines, maxLines)
        EditorWarnings(binding)
    }
}

@Composable private fun ExpandedEditor(binding: EditorBinding) {
    val draft = binding.draft
    var warnings by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(binding.group::collapse) { Text("收起", maxLines = 1) }
                Text(draft.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (draft.interrupted || draft.conflict != null || draft.notice.isNotEmpty()) Box {
                    TextButton({ warnings = true }) { Text("提示", color = MaterialTheme.colorScheme.error) }
                    DropdownMenu(warnings, { warnings = false }) { Column(Modifier.widthIn(max = 280.dp).padding(12.dp)) { EditorWarnings(binding) } }
                }
                IconButton({ draft.locate(false) }) { Icon(Icons.Outlined.VerticalAlignTop, "定位到首行") }
                IconButton({ draft.locate(true) }) { Icon(Icons.Outlined.VerticalAlignBottom, "定位到末行") }
            }
            NativeEditor(binding, Modifier.fillMaxWidth().weight(1f).padding(bottom = 4.dp))
        }
    }
}

@Composable internal fun EditorOverlay(group: EditorGroup, bindings: List<EditorBinding>) {
    val active = bindings.firstOrNull { it.draft === group.expanded } ?: return
    LocalEditorWindow.current(group::collapse) { ExpandedEditor(active) }
}

@Composable internal fun EditorFormDialog(form: EditorForm, bindings: List<EditorBinding>, title: String, close: () -> Unit,
    confirm: @Composable () -> Unit, content: @Composable () -> Unit) {
    val group = form.group
    val active = bindings.firstOrNull { it.draft === group.expanded }
    val holder = rememberSaveableStateHolder()
    LocalEditorWindow.current({ if (active != null) group.collapse() else if (!form.saving) close() }) {
        if (active != null) ExpandedEditor(active) else Surface(Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Box(Modifier.weight(1f, fill = false)) { holder.SaveableStateProvider("fields") { content() } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(close, enabled = !form.saving) { Text("取消") }; confirm()
                }
            }
        }
    }
}
