@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.UiApplier
import cn.shishu.study.ui.ComposeJvmHost.clock
import cn.shishu.study.ui.ComposeJvmHost.click
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import cn.shishu.core.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.sql.DriverManager
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class LongReaderCardTest {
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
        val locals = ComposeJvmHost.locals()
        fun labeled(label: String) = root.labeled(label)
        suspend fun click(label: String) = root.click(label)
        try {
            composition.setContent {
                CompositionLocalProvider(*locals, LocalReaderPlatform provides platform) {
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
