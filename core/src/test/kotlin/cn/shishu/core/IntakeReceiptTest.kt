package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

internal fun completeIntake(s: Snapshot, item: Item, configured: Boolean = true, online: Boolean = true): Snapshot {
    val draft = TaskQueue.reconcile(s, Captures.begin(s, item))
    return TaskQueue.reconcile(draft, Captures.finish(draft, item.id), { configured }, online)
}

class IntakeReceiptTest {
    @Test fun localNoteRoundTripAndRepeatedFinishKeepSameReceipt() {
        val note = Item(kind = ItemKind.NOTE, collection = ItemCollection.NOTE, text = "合成课堂笔记")
        val draft = Captures.begin(Snapshot(), note)
        val closed = Captures.finish(draft, note.id)
        val saved = Intakes.finish(closed, closed.captures.single())
        val loaded = RecordCodec.decode(RecordCodec.encode(saved))
        assertEquals(saved, loaded); assertEquals(loaded, Intakes.finish(loaded, loaded.captures.single()))
        assertEquals(loaded.receipts.single().id, loaded.item(note.id).currentIntakeId)
        assertTrue(LibraryProjector().update(loaded).intakes.getValue(note.id).summary.contains("只存本机"))
        assertTrue(loaded.tasks.isEmpty()); assertTrue(loaded.events.isEmpty())
    }

    @Test fun oldChildrenStayReadableWithoutInventingReceiptsOrNumbers() {
        val source = Item(title = "原页"); val child = Item(text = "合成子题", sourceIds = listOf(source.id), sourceProblemIndex = 6)
        val old = Snapshot(schema = 6, items = listOf(source, child)); val loaded = RecordCodec.decode(RecordCodec.encode(old))
        assertEquals(7, loaded.schema); assertEquals(listOf(source, child), loaded.items); assertTrue(loaded.receipts.isEmpty())
        assertEquals("合成子题", IntakeProjector.title(loaded.item(child.id))); assertTrue(loaded.tasks.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { Migrations.upgrade(old.copy(schema = 8)) }
    }
}
