@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import android.content.ContextWrapper
import android.content.res.Configuration
import android.widget.FrameLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.UiApplier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import cn.shishu.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.sql.DriverManager
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class LongReaderCardTest {
    private val clock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { delay(5); return onFrame(System.nanoTime()) }
    }

    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { instance, method, args ->
        when (method.name) { "equals" -> instance === args[0]; "hashCode" -> System.identityHashCode(instance)
            "toString" -> T::class.java.simpleName; else -> error("Unexpected platform call: ${method.name}") }
    } as T

    @OptIn(ExperimentalFoundationApi::class)
    @Test fun analysisCardActuallyOpensTurnsAndJumpsWithoutSendingOrWriting() = runBlocking(clock) {
        val root = LayoutNode()
        val composer = Recomposer(coroutineContext)
        val composition = Composition(UiApplier(root), composer)
        val runner = launch { composer.runRecomposeAndApplyChanges() }
        val source = "首行" + "中".repeat(2388) + "\\[" + "x+".repeat(1600) + "R\\]\n末行"
        val message = Message(role = "assistant", task = TaskKind.ANALYZE, text = source)
        val request = message.copy(id = newId(), role = "user", text = "分析我的过程")
        val server = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0); enqueue(MockResponse().setBody("ok")) }
        val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().execute("CREATE TABLE records(type TEXT,id TEXT,owner TEXT,payload TEXT)")
        fun write(snapshot: cn.shishu.core.Snapshot) {
            db.createStatement().use { it.executeUpdate("DELETE FROM records") }
            db.prepareStatement("INSERT INTO records VALUES(?,?,?,?)").use { statement ->
                for (row in RecordCodec.encode(snapshot)) {
                    statement.setString(1, row.type); statement.setString(2, row.id); statement.setString(3, row.owner)
                    statement.setString(4, row.payload); statement.executeUpdate()
                }
            }
        }
        fun read() = RecordCodec.decode(db.createStatement().use { statement -> statement.executeQuery("SELECT * FROM records").use { rows ->
            buildList { while (rows.next()) add(LogicalRecord(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4))) }
        } })
        fun changes() = db.createStatement().use { it.executeQuery("SELECT total_changes()").use { rows -> rows.next(); rows.getInt(1) } }
        write(cn.shishu.core.Snapshot(messages = listOf(request, message)))
        val before = read(); val baseline = changes()
        val resend = {
            server.url("/synthetic").toUrl().openStream().use { it.readBytes() }
            write(before.copy(messages = before.messages + request.copy(id = newId())))
        }
        var painting: Pair<Boolean, ReaderPage>? = null
        var enterPage: ((String) -> Unit)? = null
        var visibleOffset: ((Int) -> Unit)? = null
        var receiving by mutableStateOf(true)
        val task = StudyTask(kind = TaskKind.ANALYZE, responseId = message.id, status = TaskStatus.RUNNING)
        val platform = object : ReaderPlatform {
            @Composable override fun Window(full: Boolean, close: () -> Unit, content: @Composable () -> Unit) = content()
            @Composable override fun PageNumber(value: String, count: Int, change: (String) -> Unit) { SideEffect { enterPage = change } }
            @Composable override fun Formula(doc: LongReader, page: Int, full: Boolean, offset: Int, modifier: Modifier, onOffset: (Int) -> Unit) {
                SideEffect { painting = full to doc.pages[page]; visibleOffset = onOffset }
            }
        }
        val config = Configuration()
        val context = ContextWrapper(null)
        val view = FrameLayout(context)
        val locals = arrayOf(LocalReaderPlatform provides platform, LocalContext provides context, LocalView provides view,
            LocalInspectionMode provides true, LocalConfiguration provides config, LocalDensity provides Density(1f),
            LocalOverscrollConfiguration provides null, LocalWindowInfo provides object : WindowInfo { override val isWindowFocused = true },
            LocalLayoutDirection provides LayoutDirection.Ltr, LocalFontFamilyResolver provides unused<FontFamily.Resolver>(),
            LocalHapticFeedback provides unused(), LocalClipboardManager provides unused(), LocalTextToolbar provides unused(),
            LocalFocusManager provides unused(), LocalViewConfiguration provides object : ViewConfiguration {
                override val longPressTimeoutMillis = 500L; override val doubleTapTimeoutMillis = 300L
                override val doubleTapMinTimeMillis = 40L; override val touchSlop = 8f
            })
        fun nodes(node: LayoutNode): Sequence<LayoutNode> = sequence { yield(node); node.children.forEach { yieldAll(nodes(it)) } }
        fun LayoutNode.actions(): SemanticsConfiguration {
            val result = SemanticsConfiguration()
            fun collect(node: Modifier.Node) {
                if (node is SemanticsModifierNode && node.kindSet and Nodes.Semantics.mask != 0) with(node) { result.applySemantics() }
                if (node is DelegatingNode) generateSequence(node.delegate) { it.child }.forEach(::collect)
            }
            generateSequence(this.nodes.head) { it.child }.forEach(::collect)
            return result
        }
        fun labeled(label: String) = nodes(root).firstOrNull { node ->
            node.actions().getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
        }
        suspend fun until(predicate: () -> Boolean) = withTimeout(5000) {
            while (!predicate()) { Snapshot.sendApplyNotifications(); delay(10) }
        }
        suspend fun click(label: String) {
            until { labeled(label) != null }
            val button = generateSequence(labeled(label)) { it.parent }.first { it.actions().contains(SemanticsActions.OnClick) }
            assertTrue(button.actions()[SemanticsActions.OnClick].action!!.invoke())
            Snapshot.sendApplyNotifications(); delay(20)
        }
        try {
            composition.setContent {
                CompositionLocalProvider(*locals) {
                    before.messages.forEach { row -> key(row.id) {
                        val active = receiving && row.id == message.id
                        ChatMessageCard(if (active) row.copy(text = row.text.take(2394)) else row, task.takeIf { active }, true, resend) {}
                    } }
                }
            }
            until { labeled("拾数 · 分析我的过程") != null }
            click("排版全文"); until { painting?.first == true }; assertEquals(0, painting!!.second.start)
            visibleOffset!!.invoke(2390); receiving = false; until { painting!!.second.start == 2390 }
            click("上一页"); until { painting!!.second.start == 0 }
            click("下一页"); until { painting!!.second.start == 2390 }; assertEquals(5595, painting!!.second.end)
            click("查看原文"); click("1 / 3 页")
            until { enterPage != null }; enterPage!!.invoke("3")
            Snapshot.sendApplyNotifications(); delay(20); click("跳转")
            until { labeled(OutputPolicy.page(source, 2)) != null }; click("公式排版")
            until { painting!!.second.start == 2390 }; click("下一页"); until { painting!!.second.end == source.length }
            click("返回卡片"); until { labeled("\n末行") != null }
            assertEquals(before, read()); assertEquals(0, server.requestCount); assertEquals(baseline, changes())
            click("再次发送此请求"); assertEquals(1, server.requestCount); assertTrue(changes() > baseline)
        } finally { composition.dispose(); composer.cancel(); runner.join(); db.close(); server.shutdown() }
    }
}
