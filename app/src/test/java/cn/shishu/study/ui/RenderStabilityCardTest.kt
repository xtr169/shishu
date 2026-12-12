@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.*
import androidx.compose.ui.node.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.*
import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.actions
import cn.shishu.study.ui.ComposeJvmHost.click
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class RenderStabilityCardTest {
    private val layout = object : MeasureScope {
        override val density = 1f; override val fontScale = 1f; override val layoutDirection = LayoutDirection.Ltr
    }
    private fun measure(root: LayoutNode, width: Int, groupHeight: Int): Int? {
        val block = ComposeJvmHost.nodes(root).map { it.measurePolicy }.filterIsInstance<ReaderBlockMeasure>().singleOrNull() ?: return null
        val child = object : Measurable {
            override val parentData = null
            override fun minIntrinsicHeight(width: Int) = groupHeight
            override fun maxIntrinsicHeight(width: Int) = groupHeight
            override fun minIntrinsicWidth(height: Int) = width
            override fun maxIntrinsicWidth(height: Int) = width
            override fun measure(constraints: Constraints) = object : Placeable() {
                init { measurementConstraints = constraints; measuredSize = IntSize(width, groupHeight.coerceIn(constraints.minHeight, constraints.maxHeight)) }
                override fun get(alignmentLine: AlignmentLine) = AlignmentLine.Unspecified
                override fun placeAt(position: IntOffset, zIndex: Float, layerBlock: (GraphicsLayerScope.() -> Unit)?) = Unit
            }
        }
        return with(block) { layout.measure(listOf(child), Constraints(maxWidth = width)).height }
    }

    private class Raster(val image: IntArray, override val width: Int, override val height: Int, val identity: ReaderSource,
        val first: Int, private val draw: (Raster, Int) -> Unit) : ReaderRaster {
        override val allocationBytes = image.size * 4
        override fun paint(target: DrawScope) {
            val pixels = image.copyOf()
            check(pixels.any { it != pixels[0] }); draw(this, pixels.contentHashCode())
        }
    }
    private open class Backend : ReaderPlatform {
        var width by mutableIntStateOf(360)
        var blocker: CompletableDeferred<Unit>? = null
        var indices = 0; var acquired = 0; var loads = 0; var layouts = 0; var released = 0
        var active: LiveReader? = null; var html = ""; var drawn: Pair<Raster, Int>? = null
        @Composable override fun Bounds(content: @Composable (Int, Int) -> Unit) = content(width, Int.MAX_VALUE)
        @Composable override fun Window(full: Boolean, close: () -> Unit, content: @Composable () -> Unit) = content()
        override suspend fun index(text: String, streaming: Boolean): LongReader { indices++; blocker?.await(); return super.index(text, streaming) }
        @Composable override fun Formula(live: LiveReader, modifier: Modifier) {
            val delivery = remember { acquired++; ReaderDelivery() }
            DisposableEffect(delivery) { onDispose { delivery.release(); released++; if (active?.lease === live.lease) active = null } }
            SideEffect {
                active = live
                delivery.show(live.frame(width, live.lease.environment.height), { loads++; html = it }, { _, applied -> layouts++; applied(true) })
            }
        }
        fun capture(live: LiveReader) {
            val formula = live.doc.formulas(live.doc.pages[live.slice.page]).first()
            val numerator = Regex("""\\frac\{Q_(\d+)\}\{r\^2\}""").find(html)!!.groupValues[1]
            live.capture(live.request.offset, formula.end) {
                val env = live.lease.environment
                val image = IntArray(width * env.height) { env.background }
                fun glyph(bits: Int, left: Int, top: Int, scale: Int) {
                    for (row in 0 until 5 * scale) for (column in 0 until 3 * scale) {
                        if (bits and (1 shl (14 - 3 * (row / scale) - column / scale)) != 0) image[(top + row) * width + left + column] = env.foreground
                    }
                }
                val digits = intArrayOf(0x7b6f, 0x2c97, 0x73e7, 0x73cf, 0x5bc9, 0x79cf, 0x79ef, 0x7249, 0x7bef, 0x7bcf)
                glyph(0x7b7b, 10, 8, 3); numerator.forEachIndexed { index, digit -> glyph(digits[digit.digitToInt()], 21 + index * 5, 20, 1) }
                image.fill(env.foreground, 29 * width + 7, 29 * width + 36); glyph(0x0f24, 14, 34, 3); glyph(digits[2], 25, 32, 1)
                Raster(image, width, env.height, live.lease.source, live.request.offset) { raster, checksum -> drawn = raster to checksum }
            }
        }
        fun counts() = listOf(indices, acquired, loads, layouts, released)
    }

    private data class First(val pixels: Pair<Raster, Int>?, val height: Int?, val excerpt: Boolean, val controls: Boolean)
    private fun first(root: LayoutNode, backend: Backend, text: String): First {
        val surface = ComposeJvmHost.nodes(root).firstOrNull { it.actions().getOrNull(SemanticsProperties.ContentDescription)?.isNotEmpty() == true &&
            generateSequence(it.nodes.head) { node -> node.child }.any { node -> node is DrawModifierNode } }
        backend.drawn = null
        if (surface != null) {
            val draw = generateSequence(surface.nodes.head) { it.child }.filterIsInstance<DrawModifierNode>().single()
            val target = Proxy.newProxyInstance(ContentDrawScope::class.java.classLoader, arrayOf(ContentDrawScope::class.java)) { _, method, _ ->
                check(method.name == "drawContent"); null
            } as ContentDrawScope
            with(draw) { target.draw() }
        }
        return First(backend.drawn, measure(root, backend.width, 1), root.labeled(text.take(220)) != null, root.labeled("排版全文") != null)
    }

    @Test fun disposedProductionMessageAndItemCardsPaintTheirPriorRasterOnFirstMeasureWithIndexSuspended() = runBlocking(ComposeJvmHost.clock) {
        val root = LayoutNode(); val recomposer = Recomposer(coroutineContext); val composition = Composition(UiApplier(root), recomposer)
        val runner = launch { recomposer.runRecomposeAndApplyChanges() }; val backend = Backend()
        val sources = (0..10).map { if (it == 4) 0 else it }.map { "合成来源$it\n\\[\\frac{Q_$it}{r^2}\\]\n" + "代入有限点，检查定义域。\n".repeat(225) + "末行$it" }
        val note = Item(text = sources[0], collection = ItemCollection.NOTE); val question = Item(text = note.text)
        val rows = sources.mapIndexed { index, value -> Message(itemId = if (index == 4) question.id else note.id,
            role = if (index == 4) "user" else "assistant", task = TaskKind.ANALYZE, text = value) }
        val evidence = LearningEvent(itemId = question.id, kind = EvidenceKind.SELF_UNDERSTOOD, detail = "合成自述，不是独立做对")
        val store = ReaderStoreProbe(cn.shishu.core.Snapshot(items = listOf(note, question), messages = rows, events = listOf(evidence)))
        val messages = rows.map { row -> store.before.messages.single { it.id == row.id } }; val item = store.before.items.single { it.id == note.id }
        val locals = ComposeJvmHost.locals(); var selected by mutableIntStateOf(0); var event by mutableIntStateOf(0)
        var shelf by mutableStateOf(ReaderShelf<ReaderRaster>()); var content by mutableStateOf(messages[0].text)
        var streaming by mutableStateOf(false); var large by mutableStateOf(false); var dark by mutableStateOf(false)
        val inputTask = StudyTask(kind = TaskKind.ANALYZE, responseId = messages[0].id, status = TaskStatus.RUNNING)
        val presented = mutableMapOf<Int, First>(); val marks = mutableMapOf<Int, First>()
        suspend fun change(update: () -> Unit): First {
            update(); val next = ++event; Snapshot.sendApplyNotifications(); until { next in presented }; return presented.getValue(next)
        }
        suspend fun settle(): First {
            until { backend.active?.current() == true }; val live = backend.active!!
            val height = 148 + 68 + (if (live.slice.count > 1) 48 else 0) + selected
            assertEquals(height, measure(root, backend.width, height)); backend.capture(live)
            until { backend.active == null }; return first(root, backend, "not a card").also {
                assertNotNull(it.pixels); assertEquals(live.lease.source, it.pixels!!.first.identity); assertEquals(height, it.height); assertTrue(it.controls)
            }
        }
        suspend fun hot(index: Int) {
            val before = backend.counts(); val returned = change { selected = index }; val original = marks.getValue(index)
            assertSame(original.pixels!!.first, returned.pixels?.first); assertEquals(original, returned)
            delay(20); assertEquals(before, backend.counts())
        }
        try {
            composition.setContent {
                val serial = event; val which = selected; val text = if (which == 11) item.text else if (which == 0) content else sources[which]
                CompositionLocalProvider(*locals, LocalReaderPlatform provides backend, LocalReaderShelf provides shelf,
                    LocalDensity provides Density(1f, if (large) 1.6f else 1f)) {
                    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) { key(which) {
                        if (which == 11) ItemBodyReader(item) else ChatMessageCard(messages[which].copy(text = text),
                            inputTask.takeIf { which == 0 && streaming }, true, { store.resend(messages[which]) }) {}
                    } }
                }
                SideEffect { if (serial !in presented) presented[serial] = first(root, backend, text) }
            }
            until { presented.containsKey(0) }; assertTrue(presented.getValue(0).excerpt); marks[0] = settle()
            for (index in listOf(1, 2, 3, 4, 11)) {
                val cold = change { selected = index }; assertNull(cold.pixels); assertTrue(cold.excerpt); marks[index] = settle()
            }
            assertEquals(listOf(6, 6, 6, 0, 6), backend.counts()); assertNotEquals(marks[0]!!.pixels!!.second, marks[3]!!.pixels!!.second)
            assertEquals(marks[0]!!.pixels!!.second, marks[4]!!.pixels!!.second); assertNotEquals(marks[0]!!.pixels!!.first.identity, marks[4]!!.pixels!!.first.identity)
            assertNotSame(marks[0]!!.pixels!!.first, marks[11]!!.pixels!!.first); assertNotEquals(marks[0]!!.pixels!!.first.identity, marks[11]!!.pixels!!.first.identity)
            backend.blocker = CompletableDeferred()
            for (index in listOf(0, 3, 11, 2, 1, 0, 1, 2, 3, 0)) hot(index)
            val before = backend.counts(); val append = change { content += "新段"; streaming = true }
            assertNull(append.pixels); assertTrue(append.excerpt); until { backend.indices > before.first() }; assertEquals(before[2], backend.loads)
            backend.blocker!!.complete(Unit); backend.blocker = null; settle(); assertNull(change { streaming = false }.pixels); settle()
            assertNull(change { content = content.replace("来源0", "编辑0") }.pixels); settle()
            hot(2); assertNull(change { backend.width = 320 }.pixels); settle(); assertNull(change { large = true }.pixels); settle()
            assertNull(change { dark = true }.pixels); settle()
            for (index in (3..10) + 0) { assertNull(change { selected = index }.pixels); settle() }
            val prior = backend.loads; assertNull(change { selected = 2 }.pixels); settle(); assertEquals(prior + 1, backend.loads)
            val beforeRoute = backend.loads; assertNull(change { shelf.close(); shelf = ReaderShelf() }.pixels); settle(); assertEquals(beforeRoute + 1, backend.loads)
            assertTrue(shelf.pictureCount <= 8); assertEquals(backend.acquired, backend.released)
            assertEquals(listOf(23, 23, 23, 0, 23), backend.counts()); change { selected = 4 }
            assertEquals(store.before, store.read()); assertEquals(listOf(evidence), store.read().events)
            assertEquals(0, store.requests); assertEquals(store.baseline, store.changes())
            root.click("再次发送此请求"); assertEquals(1, store.requests); assertTrue(store.changes() > store.baseline)
        } finally { composition.dispose(); recomposer.cancel(); runner.join(); shelf.close(); store.close() }
    }

    @Test fun restoredSecondPageAndRawCardSurviveUnmountWithoutAcceptingTheDepartedReadersCallbacks() = runBlocking(ComposeJvmHost.clock) {
        val value = "首页\\[\\frac{Q_1}{r^2}\\]\n".padEnd(2399, '甲') + "\n第二段标记\\[\\frac{Q_2}{r^2}\\]\n末行"
        val message = Message(role = "assistant", task = TaskKind.ANALYZE, text = value)
        val root = LayoutNode(); val recomposer = Recomposer(coroutineContext); val composition = Composition(UiApplier(root), recomposer)
        val runner = launch { recomposer.runRecomposeAndApplyChanges() }; val backend = Backend(); val shelf = ReaderShelf<ReaderRaster>()
        val locals = ComposeJvmHost.locals(); var mounted by mutableStateOf(true)
        suspend fun remove() { mounted = false; until { root.labeled("拾数 · 分析我的过程") == null } }
        try {
            composition.setContent { CompositionLocalProvider(*locals, LocalReaderPlatform provides backend, LocalReaderShelf provides shelf) {
                if (mounted) ChatMessageCard(message, null, false, { error("unexpected request") }) {}
            } }
            until { backend.active != null }; measure(root, 360, 264); backend.capture(backend.active!!); until { backend.active == null }
            root.click("排版全文"); until { backend.active?.request?.full == true }; val firstPage = backend.active!!
            root.click("下一页"); until { backend.active?.slice?.page == 1 }; val secondPage = backend.active!!
            val fullCounts = backend.counts(); secondPage.observe(2400); secondPage.observe(2402); firstPage.observe(10)
            assertEquals(2402, secondPage.lease.position.offset); assertEquals(fullCounts, backend.counts()); root.click("返回卡片")
            until { backend.active?.request?.full == false }; val card = backend.active!!
            assertEquals(2402, card.request.offset); assertEquals(1, card.slice.page); measure(root, 360, 283); backend.capture(card)
            until { backend.active == null }; val before = first(root, backend, value); assertEquals(2402, before.pixels!!.first.first)
            remove(); backend.blocker = CompletableDeferred(); val counts = backend.counts(); mounted = true
            until { root.labeled("拾数 · 分析我的过程") != null }; assertEquals(before, first(root, backend, value)); assertEquals(counts, backend.counts())
            card.capture(2402, value.length) { error("stale preview paint") }; secondPage.observe(2404); assertNotNull(root.labeled("2 / 2 页"))
            backend.blocker!!.complete(Unit); backend.blocker = null; root.click("查看原文"); val raw = OutputPolicy.page(value, 1)
            until { root.labeled(raw) != null }; assertEquals(301, measure(root, 360, 301)); until { ComposeJvmHost.nodes(root).any { (it.measurePolicy as? ReaderBlockMeasure)?.retainedHeight == 301 } }
            remove(); backend.blocker = CompletableDeferred(); val rawCounts = backend.counts(); mounted = true
            until { root.labeled("拾数 · 分析我的过程") != null }; assertNotNull(root.labeled(raw)); assertNotNull(root.labeled("公式排版"))
            assertEquals(301, measure(root, 360, 1)); assertEquals(rawCounts, backend.counts())
        } finally { composition.dispose(); recomposer.cancel(); runner.join(); shelf.close() }
    }

    @Test fun lateIndexOfReplacedStreamCannotReplaceItsNewNeighbourOrLoadOverTheSettledCard() = runBlocking(ComposeJvmHost.clock) {
        val stable = Message(role = "assistant", task = TaskKind.ANALYZE, text = "已读\\[\\frac{Q_3}{r^2}\\]")
        val obsolete = stable.copy(id = newId(), text = "待撤版本\\[\\frac{Q_4}{r^2}\\]")
        val changed = obsolete.copy(text = "当前版本\\[\\frac{Q_5}{r^2}\\]")
        var late: Continuation<LongReader>? = null
        val backend = object : Backend() {
            override suspend fun index(text: String, streaming: Boolean): LongReader {
                if (text != obsolete.text) return super.index(text, streaming)
                indices++; return suspendCoroutine { late = it }
            }
        }
        val root = LayoutNode(); val recomposer = Recomposer(coroutineContext); val composition = Composition(UiApplier(root), recomposer)
        val runner = launch { recomposer.runRecomposeAndApplyChanges() }; val shelf = ReaderShelf<ReaderRaster>(); val locals = ComposeJvmHost.locals()
        var incoming by mutableStateOf<Message?>(null); val task = StudyTask(kind = TaskKind.ANALYZE, responseId = changed.id, status = TaskStatus.RUNNING)
        fun card(id: String) = ComposeJvmHost.nodes(root).single { it.actions().getOrNull(SemanticsProperties.TestTag) == id }
        fun deliver() { val waiting = late; late = null; waiting?.resume(LongReader.index(obsolete.text, true)) }
        suspend fun settle(row: Message) {
            until { backend.active?.doc?.text == row.text }; measure(card(row.id), 360, 219); backend.capture(backend.active!!); until { backend.active == null }
        }
        try {
            composition.setContent { CompositionLocalProvider(*locals, LocalReaderPlatform provides backend, LocalReaderShelf provides shelf) {
                for (row in listOfNotNull(stable, incoming)) key(row.id) { Box(Modifier.semantics { testTag = row.id }) {
                    ChatMessageCard(row, task.takeIf { row.id == changed.id }, false, { error("unexpected request") }) {}
                } }
            } }
            settle(stable); val read = first(card(stable.id), backend, "")
            incoming = obsolete; until { late != null }; assertNotNull(root.labeled(obsolete.text)); assertEquals(read, first(card(stable.id), backend, ""))
            incoming = changed; settle(changed); val current = first(card(changed.id), backend, "")
            assertNotEquals(read.pixels!!.second, current.pixels!!.second); deliver(); delay(30); Snapshot.sendApplyNotifications(); delay(30)
            assertNull(root.labeled(obsolete.text)); assertEquals(current, first(card(changed.id), backend, "")); assertEquals(read, first(card(stable.id), backend, ""))
            assertEquals(listOf(3, 2, 2, 0, 2), backend.counts())
        } finally { deliver(); composition.dispose(); recomposer.cancel(); runner.join(); shelf.close() }
    }
}
