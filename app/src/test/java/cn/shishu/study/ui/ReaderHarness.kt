@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.layout.*
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.UiApplier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.*
import org.junit.Assert.*

internal class DesktopMeasure(val block: ReaderBlock, val environment: ReaderEnvironment, val lease: ReaderShelf.Lease?,
    private val painter: DesktopPainter, val reject: (Int) -> Unit) : MeasurePolicy {
    private val scope = object : MeasureScope {
        override val density = 1f
        override val fontScale = environment.scale
        override val layoutDirection = LayoutDirection.Ltr
    }
    private lateinit var measured: DesktopFrame
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val offset = if (block.display) lease?.horizontal(block.runs.single().offset) ?: 0 else 0
        measured = painter.frame(block, constraints.maxWidth, environment.font, offset, environment.foreground)
        return layout(measured.width, measured.height) {}
    }
    fun frame(): DesktopFrame {
        val result = scope.measure(emptyList(), Constraints(maxWidth = environment.width))
        check(result.height == measured.height && result.width == measured.width)
        return measured
    }
}

internal open class ReaderBackend : ReaderPlatform {
    val painter = DesktopPainter()
    var width by mutableIntStateOf(320)
    var blocker: CompletableDeferred<Unit>? = null
    var calls = 0
    var empty = false
    var fail = false
    @Composable override fun Bounds(content: @Composable (Int) -> Unit) = content(width)
    override suspend fun paint(doc: InlineDocument, row: InlineRow, environment: ReaderEnvironment): Map<Int, MathLayout> {
        calls++; blocker?.await()
        if (fail) error("synthetic paint failure")
        val backend = if (!empty) painter else object : DesktopPainter() {
            override fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int) = IntArray(width * height)
        }
        return doc.typeset(row, environment, backend)
    }
    @Composable override fun Block(block: ReaderBlock, environment: ReaderEnvironment, lease: ReaderShelf.Lease?, reject: (Int) -> Unit) {
        Layout(content = { super.Block(block, environment, lease, reject) },
            measurePolicy = DesktopMeasure(block, environment, lease, painter, reject))
    }
}

internal class ReaderHarness(scope: CoroutineScope, val platform: ReaderBackend) {
    val root = LayoutNode()
    private val recomposer = Recomposer(scope.coroutineContext)
    private val composition = Composition(UiApplier(root), recomposer)
    private val runner = scope.launch { recomposer.runRecomposeAndApplyChanges() }
    private var rows by mutableStateOf(emptyList<Pair<ReadingInterval, Int>>())
    private var marker by mutableIntStateOf(0)
    private var applied = -1
    private var outerScale = 0f
    private var outerShelf: ReaderShelf? = null
    var shelf by mutableStateOf(ReaderShelf())
    var scale by mutableFloatStateOf(1f)
    var dark by mutableStateOf(false)
    init {
        val locals = ComposeJvmHost.locals()
        composition.setContent {
            val current = marker
            val currentRows = rows
            val scheme = if (dark) darkColorScheme() else lightColorScheme()
            CompositionLocalProvider(*locals, LocalReaderPlatform provides platform, LocalReaderShelf provides shelf,
                LocalDensity provides Density(1f, scale)) {
                MaterialTheme(colorScheme = scheme) {
                    val context = readerContext()
                    outerScale = context.environment.scale; outerShelf = context.shelf
                    currentRows.forEach { (interval, index) -> key(interval.key(index)) { interval.content(index, context) } }
                }
            }
            SideEffect { applied = current }
        }
    }
    val blocks get() = ComposeJvmHost.nodes(root).map { it.measurePolicy }.filterIsInstance<DesktopMeasure>().toList()
    val formulas get() = blocks.sumOf { part -> part.block.runs.count { it.layout != null } }
    val visibleText get() = blocks.joinToString("") { it.block.original }
    suspend fun show(list: ReadingList? = null) {
        rows = list?.intervals.orEmpty().flatMap { interval -> (0 until interval.count).map { interval to it } }
        refresh()
    }
    private suspend fun refresh() {
        marker++; Snapshot.sendApplyNotifications(); until { marker == applied }
        assertEquals("host density", scale, outerScale)
        assertSame("host shelf", shelf, outerShelf)
        blocks.forEach { assertEquals("reader density", scale, it.environment.scale) }
    }
    fun horizontal(distance: Float) {
        val action = ComposeJvmHost.nodes(root).mapNotNull { it.actions().getOrNull(SemanticsActions.ScrollBy)?.action }.single()
        assertTrue(action(distance, 0f))
    }
    suspend fun traverse(list: ReadingList, endMarkers: List<String>): Int {
        val viewport = 193
        val seen = mutableListOf<String>()
        var travelled = 0
        var ink = 0
        for (interval in list.intervals) for (index in 0 until interval.count) {
            rows = listOf(interval to index); refresh()
            if (interval.type(index) != "text") continue
            if (visibleText.contains("\\[")) until { formulas > 0 }
            ink += formulas
            for (part in blocks) {
                val frame = part.frame()
                val target = endMarkers.firstOrNull { part.block.original.endsWith(it) }
                var offset = 0
                while (true) {
                    val end = minOf(frame.height, offset + viewport)
                    if (target != null && frame.baselines.last() in offset until end && end == frame.height) {
                        assertTrue(frame.marks(maxOf(offset, frame.baselines.last() - 10), end) > 0)
                        seen.add(target)
                    }
                    if (end == frame.height) break
                    offset = minOf(offset + viewport - 17, frame.height - viewport)
                }
                travelled += frame.height
            }
        }
        assertTrue(travelled > 10 * viewport); assertEquals(endMarkers, seen)
        return ink
    }
    suspend fun close() { composition.dispose(); recomposer.cancel(); runner.join(); shelf.close() }
}

internal fun readerTest(platform: ReaderBackend = ReaderBackend(), test: suspend ReaderHarness.() -> Unit) = runBlocking(ComposeJvmHost.clock) {
    val harness = ReaderHarness(this, platform)
    try { harness.test() } finally { harness.close() }
}

internal fun reply(message: Message, task: StudyTask? = null) = ReadingList().apply {
    ChatMessageCard(message, task, false, { error("unexpected request") }) {}
}
