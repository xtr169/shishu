package cn.shishu.study.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.shishu.core.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable internal fun MathText(text: String, source: ReaderSource, streaming: Boolean = false) {
    if (readerHidden) return
    val shelf = LocalReaderShelf.current ?: remember { ReaderShelf() }
    val revision = remember(shelf, source, text, streaming) { shelf.revision(source, text, streaming) }
    val platform = LocalReaderPlatform.current
    platform.Bounds { width, maxHeight ->
        val density = LocalDensity.current
        val config = LocalConfiguration.current
        val env = ReaderEnvironment(width, with(density) { 148.dp.roundToPx() }.coerceAtLeast(1), density.density, density.fontScale,
            with(density) { 16.sp.toPx() }, MaterialTheme.colorScheme.onSurface.toArgb(), MaterialTheme.colorScheme.surface.toArgb(),
            config.uiMode, MaterialTheme.typography.hashCode(), LocalLayoutDirection.current == LayoutDirection.Rtl, maxBlockHeight = maxHeight,
            locales = config.locales?.toLanguageTags()?.hashCode() ?: 0, fontWeight = if (android.os.Build.VERSION.SDK_INT >= 31) config.fontWeightAdjustment else 0)
        val holder = remember(shelf, source, revision, env) { object : RememberObserver {
            val lease = shelf.bind(source, text, revision, env)
            override fun onRemembered() = Unit
            override fun onAbandoned() = lease.release()
            override fun onForgotten() = lease.release()
        } }
        key(holder.lease) { ReaderBody(text, holder.lease, platform) }
    }
}

@Composable private fun ReaderBody(text: String, lease: ReaderLease, platform: ReaderPlatform) {
    var ticket by remember { mutableLongStateOf(lease.turn) }
    val indexed = remember { mutableStateOf<LongReader?>(null) }
    key(ticket) { ReaderTurn(text, lease, platform, ticket, indexed) { ticket = it } }
}

@Composable private fun ReaderTurn(text: String, lease: ReaderLease, platform: ReaderPlatform, turn: Long,
    indexState: MutableState<LongReader?>, onTurn: (Long) -> Unit) {
    var doc by indexState
    val request = remember { lease.position }
    var card by remember { mutableStateOf(lease.card(turn)) }
    var jump by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val streaming = lease.revision.streaming
    LaunchedEffect(Unit) {
        if (card == null && doc == null && lease.accepts(turn)) {
            val indexed = platform.index(text, streaming)
            if (lease.accepts(turn)) doc = indexed
        }
    }
    val retained = card
    val indexed = doc
    val slice = retained?.slice ?: indexed?.let { ReaderSlice.at(it, request) }
    if (slice == null) {
        val start = request.offset.coerceIn(0, text.length)
        val excerpt = text.substring(start, minOf(text.length, start + 220)).ifEmpty { "暂未收到内容；正在等待模型。" }
        if (!request.full) Text(excerpt, maxLines = 6) else {
            Spacer(Modifier.fillMaxWidth().height(with(LocalDensity.current) { lease.backgroundHeight.toDp() }))
            platform.Window(true, { if (lease.move(turn, lease.position.close())) onTurn(lease.turn) }) { Surface { Text(excerpt) } }
        }
        return
    }
    fun promote(result: ReaderCard) { if (lease.accepts(turn)) { card = result; doc = null } }
    fun move(next: ReaderPosition, withIndex: LongReader? = doc) {
        if (lease.move(turn, next)) { doc = if (lease.card(lease.turn) == null) withIndex else null; onTurn(lease.turn) }
    }
    fun navigate(destination: (ReaderPosition, LongReader) -> ReaderPosition) {
        if (indexed != null) move(destination(lease.position, indexed), indexed)
        else if (pending?.isActive != true) pending = scope.launch {
            val ready = platform.index(text, streaming)
            if (lease.accepts(turn)) move(destination(lease.position, ready), ready)
        }
    }
    fun pageTo(page: Int) = navigate { position, ready -> position.go(ready, page) }
    val full = request.full; val raw = request.raw
    @Composable fun Controls() {
        if (full || slice.hasMath || slice.count > 1 || raw) Column {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (full) TextButton({ move(lease.position.close()) }) { Text("返回卡片") }
                else if (slice.hasMath) TextButton({ navigate { position, _ -> position.open() } }) { Text("排版全文") }
                if (slice.hasMath || slice.count > 1 || raw) TextButton({ navigate { position, _ -> position.copy(raw = !raw) } }) { Text(if (raw) "公式排版" else "查看原文") }
            }
            if (slice.count > 1) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ pageTo(slice.page - 1) }, enabled = slice.page > 0) { Text("上一页") }
                TextButton({ jump = true }) { Text("${slice.page + 1} / ${slice.count} 页") }
                TextButton({ pageTo(slice.page + 1) }, enabled = slice.page < slice.count - 1) { Text("下一页") }
            }
        }
    }
    @Composable fun Body(modifier: Modifier) {
        if (retained != null && slice.formula) {
            val description = remember(retained) { text.substring(retained.first, minOf(retained.end, retained.first + 2400)) }
            platform.Picture({ lease.pixels(turn) }, description, modifier)
        } else if (!raw && (full || slice.formula)) {
            if (indexed != null) platform.Formula(LiveReader(lease, turn, indexed, slice, request, ::promote), modifier)
        } else {
            val visible = remember(slice) { text.substring(slice.start, slice.end) }
            Column(if (full) modifier.verticalScroll(rememberScrollState()) else modifier) {
                SelectionContainer { Text(visible.ifEmpty { "暂未收到内容；正在等待模型。" }) }
            }
        }
    }
    if (full) {
        Spacer(Modifier.fillMaxWidth().height(with(LocalDensity.current) { lease.backgroundHeight.toDp() }))
        platform.Window(true, { move(lease.position.close()) }) {
            Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                Controls(); HorizontalDivider(); Body(Modifier.weight(1f).fillMaxWidth())
            } }
        }
    } else Layout(content = { Column(Modifier.fillMaxWidth()) {
        if (slice.formula) Text("排版预览", style = MaterialTheme.typography.labelLarge)
        Controls(); Body(if (slice.formula) Modifier.fillMaxWidth().height(148.dp) else Modifier.fillMaxWidth())
    } }, measurePolicy = ReaderBlockMeasure(retained?.blockHeight) { measured ->
        if (retained == null) {
            lease.measured(turn, measured)
            if (!slice.formula) lease.plain(turn, slice)?.let(::promote)
        }
    })
    if (jump) platform.Window(false, { jump = false }) {
        var input by remember { mutableStateOf((slice.page + 1).toString()) }
        val chosen = input.toIntOrNull()?.takeIf { it in 1..slice.count }
        Surface(shape = MaterialTheme.shapes.large) { Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text(if (raw) "跳转原文页" else "跳转排版页", style = MaterialTheme.typography.titleMedium)
            platform.PageNumber(input, slice.count) { input = it.take(8) }
            Row { TextButton({ jump = false }) { Text("取消") }; TextButton({ chosen?.let { pageTo(it - 1); jump = false } }, enabled = chosen != null) { Text("跳转") } }
        } }
    }
}
