package cn.shishu.study.ui

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.shishu.core.*
import kotlinx.coroutines.*

internal val LocalReaderShelf = compositionLocalOf<ReaderShelf?> { null }
private val LocalReaderHidden = compositionLocalOf { false }
internal val LocalReaderPlatform = staticCompositionLocalOf<ReaderPlatform> { object : ReaderPlatform {} }

@Composable internal fun ReaderRoute(visit: Any, budget: ReaderBudget, current: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shelf by remember(visit) { mutableStateOf(ReaderShelf(budget)) }
    var hidden by remember(visit) { mutableStateOf(!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(context, visit, lifecycle) {
        fun reset() { shelf.close(); shelf = ReaderShelf(budget) }
        val callbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = reset()
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory() }
        }
        val observer = LifecycleEventObserver { _, event -> when (event) {
            Lifecycle.Event.ON_STOP -> { hidden = true; reset() }
            Lifecycle.Event.ON_START -> hidden = false
            else -> Unit
        } }
        lifecycle.addObserver(observer); context.registerComponentCallbacks(callbacks)
        onDispose { lifecycle.removeObserver(observer); context.unregisterComponentCallbacks(callbacks); shelf.close() }
    }
    SideEffect { if (!current) shelf.retire() }
    CompositionLocalProvider(LocalReaderShelf provides shelf, LocalReaderHidden provides hidden, content = content)
}

private val formulaQueue = Dispatchers.Default.limitedParallelism(1)

private class RowOwner(val lease: ReaderShelf.Lease?) : RememberObserver {
    override fun onRemembered() = Unit
    override fun onForgotten() { lease?.release() }
    override fun onAbandoned() { lease?.release() }
}

internal interface ReaderPlatform {
    @Composable fun Bounds(content: @Composable (Int) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxWidth()) { content(constraints.maxWidth) }
    }
    suspend fun paint(doc: InlineDocument, row: InlineRow, environment: ReaderEnvironment) = withContext(formulaQueue) {
        doc.typeset(row, environment, AndroidMath()) { ensureActive() }
    }
    @Composable fun Block(block: ReaderBlock, environment: ReaderEnvironment, lease: ReaderShelf.Lease?, reject: (Int) -> Unit) {
        if (block.display) DisplayFormula(block.runs.single(), environment, lease, reject) else Paragraph(block, environment, reject)
    }
}

internal data class ReaderContext(val platform: ReaderPlatform, val shelf: ReaderShelf, val hidden: Boolean,
    val environment: ReaderEnvironment, val density: Density)

@Composable internal fun readerContext(): ReaderContext {
    val shelf = LocalReaderShelf.current ?: remember { ReaderShelf() }
    val style = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val background = MaterialTheme.colorScheme.surface.toArgb()
    val configuration = LocalConfiguration.current.hashCode()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val environment = ReaderEnvironment(0, with(density) { style.fontSize.toPx() }, color, background,
        density.density, density.fontScale, configuration, style.hashCode(), rtl)
    return ReaderContext(LocalReaderPlatform.current, shelf, LocalReaderHidden.current, environment, density)
}

@Composable internal fun ReaderRow(doc: InlineDocument, index: Int, source: ReaderSource, context: ReaderContext) {
    val row = remember(doc, index) { doc.row(index) }
    if (row.start == row.end) return
    val (platform, shelf, hidden) = context
    platform.Bounds { width ->
        val env = context.environment.copy(width = width)
        val request = remember(source, doc, index, env) { ReaderKey.of(source, doc, row, env) }
        key(shelf, platform, request, hidden) {
            val owner = remember {
                RowOwner(if (!hidden && width > 0 && row.formulas.any { it.problem == null }) shelf.bind(request) else null)
            }.lease
            var ink by remember { mutableStateOf(owner?.let { shelf.peek(request) }) }
            if (owner != null && ink == null) {
                LaunchedEffect(owner) {
                    val verified = try {
                        withTimeoutOrNull(3000) { platform.paint(doc, row, env) }.orEmpty()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: RuntimeException) {
                        emptyMap()
                    } catch (_: OutOfMemoryError) {
                        emptyMap()
                    }
                    ensureActive()
                    if (owner.publish(verified)) ink = verified else if (owner.current) ink = shelf.peek(request)
                }
            }
            val reject: (Int) -> Unit = remember(owner) {
                { offset ->
                    if (owner?.current == true) {
                        owner.reject(offset)
                        ink = shelf.peek(request)
                    }
                }
            }
            val blocks = remember(doc, index, ink) { doc.blocks(row, width, ink.orEmpty()) }
            CompositionLocalProvider(LocalDensity provides context.density) {
                Column(Modifier.fillMaxWidth()) { blocks.forEach { platform.Block(it, env, owner, reject) } }
            }
        }
    }
}

internal fun MathLayout.inlineBox(font: Float) = Placeholder(((width + 1) / font).em, ((height + 1) / font).em,
    PlaceholderVerticalAlign.TextCenter)

internal fun ReaderBlock.checkPlaceholders(rects: List<Rect?>, reject: (Int) -> Unit) {
    var index = 0
    for (run in runs) {
        val layout = run.layout ?: continue
        val rect = rects.getOrNull(index++)
        if (rect == null || !(rect.width >= layout.width && rect.height >= layout.height)) reject(run.offset)
    }
}

internal inline fun ReaderRun.drawOrReject(reject: (Int) -> Unit, draw: () -> Unit) {
    try {
        draw()
    } catch (_: RuntimeException) {
        reject(offset)
    } catch (_: OutOfMemoryError) {
        reject(offset)
    }
}

@Composable private fun Paragraph(block: ReaderBlock, environment: ReaderEnvironment, reject: (Int) -> Unit) {
    val inline = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        for (run in block.runs) {
            val layout = run.layout
            if (layout == null) append(run.original) else {
                val id = run.offset.toString()
                inline[id] = InlineTextContent(layout.inlineBox(environment.font)) {
                    val painter = remember { AndroidMath() }
                    Canvas(Modifier.fillMaxSize()) {
                        run.drawOrReject(reject) { painter.draw(drawContext.canvas.nativeCanvas, layout, environment.foreground) }
                    }
                }
                appendInlineContent(id, run.original)
            }
        }
    }
    val style = MaterialTheme.typography.bodyLarge.copy(color = androidx.compose.ui.graphics.Color(environment.foreground),
        lineHeight = if (inline.isEmpty()) MaterialTheme.typography.bodyLarge.lineHeight else TextUnit.Unspecified)
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth(), style, inlineContent = inline, onTextLayout = { result ->
            if (inline.isNotEmpty() && result.layoutInput.text == text) block.checkPlaceholders(result.placeholderRects, reject)
        })
    }
}

@Composable private fun DisplayFormula(run: ReaderRun, environment: ReaderEnvironment, lease: ReaderShelf.Lease?, reject: (Int) -> Unit) {
    val layout = requireNotNull(run.layout)
    val clipboard = LocalClipboardManager.current
    val limit = (layout.width - environment.width).coerceAtLeast(0).toFloat()
    var offset by remember(lease, run.offset) { mutableFloatStateOf((lease?.horizontal(run.offset) ?: 0).toFloat().coerceIn(0f, limit)) }
    fun move(delta: Float): Float {
        val before = offset
        offset = (before + delta).coerceIn(0f, limit)
        lease?.moved(run.offset, offset.toInt())
        return offset - before
    }
    fun copy(): Boolean { clipboard.setText(AnnotatedString(run.original)); return true }
    val state = rememberScrollableState { delta -> -move(-delta) }
    val horizontal = if (limit > 0) Modifier.scrollable(state, Orientation.Horizontal).semantics {
        horizontalScrollAxisRange = ScrollAxisRange({ offset }, { limit })
        scrollBy { across, _ -> move(across) != 0f }
    } else Modifier
    val painter = remember { AndroidMath() }
    val height = with(LocalDensity.current) { layout.height.toDp() }
    Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(height).then(horizontal)
        .pointerInput(run.original) { detectTapGestures(onLongPress = { copy() }) }
        .semantics { contentDescription = run.original; customActions = listOf(CustomAccessibilityAction("复制公式", ::copy)) }) {
        clipRect {
            translate(left = ((size.width - layout.width) / 2).coerceAtLeast(0f) - offset) {
                run.drawOrReject(reject) {
                    painter.draw(drawContext.canvas.nativeCanvas, layout, environment.foreground, offset, offset + size.width)
                }
            }
        }
    }
}
