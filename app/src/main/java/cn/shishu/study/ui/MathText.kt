package cn.shishu.study.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.shishu.core.LongReader
import cn.shishu.core.OutputPolicy
import cn.shishu.core.ReaderPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal interface ReaderPlatform {
    @Composable fun Window(full: Boolean, close: () -> Unit, content: @Composable () -> Unit)
    @Composable fun Formula(doc: LongReader, page: Int, full: Boolean, offset: Int, modifier: Modifier, onOffset: (Int) -> Unit)
    @Composable fun PageNumber(value: String, count: Int, change: (String) -> Unit) {
        OutlinedTextField(value, change, label = { Text("1–$count") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
}

internal val LocalReaderPlatform = staticCompositionLocalOf<ReaderPlatform> {
    object : ReaderPlatform {
        @Composable override fun Window(full: Boolean, close: () -> Unit, content: @Composable () -> Unit) {
            Dialog(close, DialogProperties(usePlatformDefaultWidth = !full), content)
        }
        @Composable override fun Formula(doc: LongReader, page: Int, full: Boolean, offset: Int, modifier: Modifier, onOffset: (Int) -> Unit) {
            ReaderWebPage(doc, page, full, offset, modifier, onOffset)
        }
    }
}

@Composable fun MathText(text: String, streaming: Boolean = false) {
    val indexed by produceState<LongReader?>(null, text, streaming) {
        value = withContext(Dispatchers.Default) { LongReader.index(text, streaming) { ensureActive() } }
    }
    val doc = indexed
    if (doc == null) { Text("正在整理本地排版…", style = MaterialTheme.typography.bodySmall); return }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var full by rememberSaveable { mutableStateOf(false) }
    var raw by rememberSaveable { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }
    var cardHeight by remember { mutableIntStateOf(0) }
    val position = ReaderPosition(offset, raw, full)
    val index = position.page(doc)
    val page = doc.pages[doc.formattedAt(offset)]
    val count = position.count(doc)
    fun move(next: ReaderPosition) { offset = next.offset; full = next.full; raw = next.raw }
    val platform = LocalReaderPlatform.current

    @Composable fun Controls() {
        if (full || doc.hasMath || count > 1 || raw) Column {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (full) TextButton({ move(position.close()) }) { Text("返回卡片") }
                else if (doc.hasMath) TextButton({ move(position.open()) }) { Text("排版全文") }
                if (doc.hasMath || count > 1 || raw) TextButton({ raw = !raw }) { Text(if (raw) "公式排版" else "查看原文") }
            }
            if (count > 1) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ move(position.go(doc, index - 1)) }, enabled = index > 0) { Text("上一页") }
                TextButton({ jump = true }) { Text("${index + 1} / $count 页") }
                TextButton({ move(position.go(doc, index + 1)) }, enabled = index < count - 1) { Text("下一页") }
            }
        }
    }

    @Composable fun Body(modifier: Modifier) {
        if (!raw && (full || page.hasMath)) {
            platform.Formula(doc, index, full, offset, modifier) { observed ->
                if (full && !raw && observed in page.start until page.end) offset = observed
            }
        } else key(doc, index, raw) {
            val visible = remember(doc, index, raw) { if (raw) OutputPolicy.page(doc.text, index) else doc.text.substring(page.start, page.end) }
            val box = if (full) modifier.verticalScroll(rememberScrollState()) else modifier
            Column(box) { SelectionContainer { Text(visible.ifEmpty { "暂未收到内容；正在等待模型。" }) } }
        }
    }

    if (full) {
        Box(Modifier.fillMaxWidth().height(with(LocalDensity.current) { cardHeight.toDp() })) {
            Text("排版全文已打开", style = MaterialTheme.typography.bodySmall)
        }
        platform.Window(true, { move(position.close()) }) {
            Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                Controls(); HorizontalDivider(); Body(Modifier.weight(1f).fillMaxWidth())
            } }
        }
    } else Column(Modifier.fillMaxWidth().onSizeChanged { cardHeight = it.height }) {
        if (!raw && page.hasMath) Text("排版预览", style = MaterialTheme.typography.labelLarge)
        Controls()
        Body(if (!raw && page.hasMath) Modifier.fillMaxWidth().height(148.dp) else Modifier.fillMaxWidth())
    }
    if (jump) platform.Window(false, { jump = false }) {
        var input by remember { mutableStateOf((index + 1).toString()) }
        val chosen = input.toIntOrNull()?.takeIf { it in 1..count }
        Surface(shape = MaterialTheme.shapes.large) { Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text(if (raw) "跳转原文页" else "跳转排版页", style = MaterialTheme.typography.titleMedium)
            platform.PageNumber(input, count) { input = it.take(8) }
            Row { TextButton({ jump = false }) { Text("取消") }; TextButton({ chosen?.let { move(position.go(doc, it - 1)); jump = false } }, enabled = chosen != null) { Text("跳转") } }
        } }
    }
}
