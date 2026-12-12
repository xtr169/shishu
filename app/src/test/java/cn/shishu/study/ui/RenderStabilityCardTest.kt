@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package cn.shishu.study.ui

import cn.shishu.core.*
import cn.shishu.study.ui.ComposeJvmHost.labeled
import cn.shishu.study.ui.ComposeJvmHost.until
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class RenderStabilityCardTest {
    private val source = "条件：\\(x=\\frac{1}{\\sqrt2}\\)，核对符号。"
    private val message = Message(role = "assistant", text = source, task = TaskKind.ANALYZE)

    @Test fun disposedMessageQuestionAndNoteReturnFirstInkWithPainterSuspended() = readerTest {
        val item = Item(text = source)
        val note = item.copy(id = newId(), kind = ItemKind.NOTE)
        val list = ReadingList().apply {
            ItemBodyReader(item); ItemBodyReader(note); ChatMessageCard(message, null, false, { error("unexpected") }) {}
        }
        show(list); until { formulas == 3 }; assertNotNull(root.labeled("笔记正文")); assertNotNull(root.labeled("题干"))
        val before = blocks.map { it.frame() }; assertTrue(before.all { it.marks() > 0 })
        show(); assertTrue(blocks.isEmpty()); platform.blocker = CompletableDeferred()
        show(list); assertEquals(3, formulas); assertEquals(3, platform.calls)
        blocks.forEachIndexed { index, block -> val now = block.frame()
            assertEquals(before[index].height, now.height); assertArrayEquals(before[index].pixels, now.pixels) }
        show(reply(message.copy(id = newId()))); assertEquals(0, formulas)
        show(); shelf.close(); shelf = ReaderShelf(); show(reply(message)); assertEquals(0, formulas)
    }
    @Test fun restoredWideScrollRejectsDepartedCallbacksAndChangedEnvironment() = readerTest {
        val row = reply(message.copy(text = "\\[" + "a+".repeat(110) + "\\Omega\\]"))
        show(row); until { formulas == 1 && blocks.single().lease != null }
        val old = blocks.single(); val left = old.frame(); horizontal(100000f); val right = old.frame()
        assertFalse(left.pixels.contentEquals(right.pixels)); show(); old.lease!!.moved(0, 0)
        platform.blocker = CompletableDeferred(); show(row); until { blocks.single().lease != null }
        assertArrayEquals(right.pixels, blocks.single().frame().pixels)
        scale = 1.5f; show(row); assertEquals(1.5f, blocks.first().environment.scale); assertEquals(0, formulas)
        scale = 1f; dark = true; show(row); assertEquals(0, formulas)
        dark = false; platform.width = 180; show(row); assertEquals(0, formulas)
    }
    @Test fun lateStreamCannotReplaceCorrectedMessageOrNeighbour() {
        var pending: Continuation<Map<Int, MathLayout>>? = null
        val backend = object : ReaderBackend() {
            override suspend fun paint(doc: InlineDocument, row: InlineRow, environment: ReaderEnvironment): Map<Int, MathLayout> {
                if (doc.streaming) return suspendCoroutine { pending = it }
                return super.paint(doc, row, environment)
            }
        }
        readerTest(backend) {
            val task = StudyTask(kind = message.task, responseId = message.id, status = TaskStatus.RUNNING)
            show(reply(message, task)); until { pending != null }
            val corrected = message.copy(text = "修订：\\(y^2\\)")
            val neighbour = message.copy(id = newId(), text = "邻居：\\(z\\)")
            val list = ReadingList().apply { for (row in listOf(corrected, neighbour)) ChatMessageCard(row, null, false, { error("unexpected") }) {} }
            show(list); until { formulas == 2 }; val before = blocks.map { it.frame().pixels }
            pending!!.resume(emptyMap()); delay(40); show(list)
            assertEquals(corrected.text + neighbour.text, visibleText); assertEquals(2, formulas)
            blocks.forEachIndexed { index, block -> assertArrayEquals(before[index], block.frame().pixels) }
        }
    }
}
