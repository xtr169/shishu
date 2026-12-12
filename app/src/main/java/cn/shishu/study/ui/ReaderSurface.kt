package cn.shishu.study.ui

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.shishu.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal interface ReaderRaster : ReaderPixels { fun paint(target: DrawScope) }
internal typealias ReaderLease = ReaderShelf<ReaderRaster>.Lease
internal data class LiveReader(val lease: ReaderLease, val turn: Long, val doc: LongReader, val slice: ReaderSlice,
    val request: ReaderPosition, val captured: (ReaderCard) -> Unit) {
    fun current() = lease.accepts(turn)
    fun frame(width: Int, height: Int) = lease.environment.let { env -> ReaderFrame(doc, slice.page, width, env.font,
        env.foreground, lease.source, lease.revision, height, request.offset, request.full, env.background) }
    fun observe(offset: Int) = lease.observe(turn, slice, offset)
    fun capture(first: Int, end: Int, paint: () -> ReaderRaster?) {
        lease.capture(turn, slice, first, end, paint)?.let(captured)
    }
}

internal interface ReaderPlatform {
    @Composable fun Bounds(content: @Composable (Int, Int) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxWidth()) { content(constraints.maxWidth.coerceAtLeast(1), constraints.maxHeight) }
    }
    @Composable fun Window(full: Boolean, close: () -> Unit, content: @Composable () -> Unit) {
        Dialog(close, DialogProperties(usePlatformDefaultWidth = !full), content)
    }
    @Composable fun Formula(live: LiveReader, modifier: Modifier) = ReaderWebPage(live, modifier)
    @Composable fun Picture(pixels: () -> ReaderRaster?, description: String, modifier: Modifier) {
        Canvas(modifier.semantics { contentDescription = description }) { pixels()?.paint(this) }
    }
    @Composable fun PageNumber(value: String, count: Int, change: (String) -> Unit) {
        OutlinedTextField(value, change, label = { Text("1–$count") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    suspend fun index(text: String, streaming: Boolean) = withContext(Dispatchers.Default) { LongReader.index(text, streaming) { ensureActive() } }
}

internal val LocalReaderPlatform = staticCompositionLocalOf<ReaderPlatform> { object : ReaderPlatform {} }
internal val LocalReaderShelf = staticCompositionLocalOf<ReaderShelf<ReaderRaster>?> { null }
private val LocalReaderHidden = staticCompositionLocalOf { false }
internal val readerHidden: Boolean @Composable get() = LocalReaderHidden.current

@Composable internal fun ReaderRoute(visit: Any, budget: ReaderBudget, current: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shelf by remember(visit) { mutableStateOf(ReaderShelf<ReaderRaster>(budget = budget)) }
    var hidden by remember(visit) { mutableStateOf(!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(context, visit, lifecycle) {
        fun reset(allowPictures: Boolean) { shelf.close(); shelf = ReaderShelf(allowPictures, budget) }
        val callbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = reset(false)
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory() }
        }
        val observer = LifecycleEventObserver { _, event -> when (event) {
            Lifecycle.Event.ON_STOP -> { hidden = true; reset(false) }
            Lifecycle.Event.ON_START -> { if (hidden) reset(true); hidden = false }
            else -> Unit
        } }
        lifecycle.addObserver(observer)
        context.registerComponentCallbacks(callbacks)
        onDispose { lifecycle.removeObserver(observer); context.unregisterComponentCallbacks(callbacks); shelf.close() }
    }
    SideEffect { if (!current) shelf.retire() }
    CompositionLocalProvider(LocalReaderShelf provides shelf, LocalReaderHidden provides hidden, content = content)
}

internal class ReaderBlockMeasure(val retainedHeight: Int?, private val measured: (Int) -> Unit) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val height = retainedHeight?.coerceIn(constraints.minHeight, constraints.maxHeight)
        val child = measurables.single().measure(if (height == null) constraints else constraints.copy(minHeight = height, maxHeight = height))
        measured(child.height)
        return layout(child.width, child.height) { child.placeRelative(0, 0) }
    }
}

@Composable internal fun readerSource(vararg path: String?) = remember(*path) { ReaderSource.of(*path) }
@Composable internal fun Message.readerSource() = readerSource("message", itemId, id, role)

@Composable internal fun ItemBodyReader(item: Item) {
    SheetCard(if (item.collection == ItemCollection.NOTE || item.kind == ItemKind.NOTE) "笔记正文" else "题干") {
        MathText(item.text, readerSource("item", item.id, "body"))
    }
}
