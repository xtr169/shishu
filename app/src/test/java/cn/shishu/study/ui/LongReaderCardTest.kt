@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.click
import cn.shishu.study.ui.ComposeJvmHost.labeled
import org.junit.Assert.*
import org.junit.Test

class LongReaderCardTest {
    @Test fun analysisStreamsToLastLineAndNextCardWithoutSendingOrWriting() = readerTest {
        val source = "首行" + "中".repeat(2388) + "\\[" + "x+".repeat(1600) + "R\\]\n末行"
        val message = Message(role = "assistant", task = TaskKind.ANALYZE, text = source)
        val request = message.copy(id = newId(), role = "user", text = "分析我的过程")
        val next = message.copy(id = newId(), text = "下一条回应")
        ReaderStoreProbe(Snapshot(messages = listOf(request, message, next))).use { probe ->
            val task = StudyTask(kind = TaskKind.ANALYZE, responseId = message.id, status = TaskStatus.RUNNING)
            show(reply(message.copy(text = source.take(2394)), task))
            assertNotNull(root.labeled("拾数 · 分析我的过程")); assertTrue(visibleText.endsWith("\\[x+"))
            val list = ReadingList().apply { probe.before.messages.forEach { row ->
                ChatMessageCard(row, null, true, { probe.resend(request) }) {}
            } }
            assertEquals(1, traverse(list, listOf("末行", "下一条回应")))
            show(ReadingList().apply { ChatMessageCard(request, null, true, { probe.resend(request) }) {} })
            assertEquals(probe.before, probe.read()); assertEquals(0, probe.requests); assertEquals(probe.baseline, probe.changes())
            root.click("再次发送此请求"); assertEquals(1, probe.requests); assertTrue(probe.changes() > probe.baseline)
        }
    }
}
