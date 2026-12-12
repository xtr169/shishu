package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class I12RenderStabilityTest {
    private val doc = InlineDocument("中\\(x+1\\)")
    private val key = ReaderKey.of(ReaderSource.of("A"), doc, doc.row(0), reading)
    private val shelf = ReaderShelf()
    private val painter = DesktopPainter()
    private val ink by lazy { doc.typeset(doc.row(0), reading, painter).also { assertEquals(1, it.size) } }
    private fun newKey(id: Int) = key.copy(source = ReaderSource.of(id.toString()))
    private fun fill(owner: ReaderKey = key) = shelf.bind(owner)!!.also { assertTrue(it.publish(ink)) }
    @Test fun receiptRequiresMeasuredWidthAndReturnsSameVerifiedGeometry() {
        assertNull(shelf.bind(key.copy(environment = reading.copy(width = 0))))
        fill().release(); assertSame(ink, shelf.peek(key)); assertTrue(shelf.retainedBytes > 0)
    }
    @Test fun streamClosureAppendAndEditedPrefixOnlyInvalidateTheirOwner() {
        fill().release()
        for (source in listOf(InlineDocument(doc.text, true), InlineDocument(doc.text + "终"), InlineDocument("前" + doc.text)))
            assertNull(shelf.peek(ReaderKey.of(key.source, source, source.row(0), reading)))
        assertSame(ink, shelf.peek(key))
    }
    @Test fun widthScaleColorsLocaleAndEditionNeverReuseOldInk() {
        fill().release()
        for (env in listOf(reading.copy(width = 721), reading.copy(scale = 2f), reading.copy(foreground = 0),
            reading.copy(background = 0), reading.copy(font = 55f), reading.copy(configuration = 2), reading.copy(edition = 3), reading.copy(rtl = true)))
            assertNull(shelf.peek(key.copy(environment = env)))
    }
    @Test fun pressureEvictsLeastRecentUnpinnedNeighbour() {
        val pinned = fill(); repeat(8) { fill(newKey(it)).release() }
        assertSame(ink, shelf.peek(newKey(0))); fill(newKey(9)).release()
        assertNull(shelf.peek(newKey(1))); assertSame(ink, shelf.peek(newKey(0))); assertTrue(pinned.current)
        pinned.release(); assertEquals(ReaderShelf.MAX_NEIGHBOURS, shelf.retainedCount)
    }
    @Test fun workingReservationAndBytePressureNeverStealDisplayedGeometry() {
        val pinned = fill(); val layout = ink.values.single()
        val huge = layout.copy(operations = List(24000) { layout.operations.first() })
        val refused = shelf.bind(newKey(11))!!; assertFalse(refused.publish(mapOf(0 to huge))); refused.release()
        repeat(10) { index ->
            val lease = shelf.bind(newKey(index))!!
            assertTrue(lease.publish(mapOf(1 to huge.copy(operations = huge.operations.take(20000)))))
            lease.release(); assertTrue(shelf.retainedBytes + ReaderShelf.SCRATCH_BYTES <= ReaderShelf.TOTAL_BYTES)
        }
        assertTrue(pinned.current); assertNull(shelf.peek(newKey(0)))
    }
    @Test fun clearRebindAndLongHistoryCannotResurrectOldTicket() {
        val first = fill(); first.release(); repeat(128) { fill(newKey(it)).release() }
        assertNull(shelf.peek(key)); assertFalse(first.publish(ink)); val next = fill(); shelf.close()
        assertFalse(next.current); assertEquals(0, shelf.retainedBytes); assertNull(shelf.bind(key))
    }
    @Test fun horizontalPositionsBelongToIntervalAndLease() {
        val old = fill(); old.moved(1, 2400); old.release(); val back = shelf.bind(key)!!
        old.moved(1, 0); assertEquals(2400, back.horizontal(1)); assertEquals(0, back.horizontal(2))
        assertEquals(0, shelf.bind(key.copy(start = 32))!!.horizontal(1))
    }
    @Test fun simultaneousClientsAndLateCallbacks() {
        val first = shelf.bind(key)!!; val other = shelf.bind(key)!!; first.release()
        assertFalse(first.publish(emptyMap())); assertTrue(other.publish(ink)); assertFalse(other.publish(emptyMap()))
        other.release(); assertSame(ink, shelf.peek(key))
    }
    @Test fun fadingRouteSharesHardBudgetAndStopsPublishing() {
        val budget = ReaderBudget(); val first = ReaderShelf(budget); val second = ReaderShelf(budget)
        val pinned = first.bind(key)!!; assertTrue(pinned.publish(ink)); first.retire()
        assertFalse(pinned.current); assertSame(ink, first.peek(key)); assertNull(second.peek(key))
        assertEquals(first.retainedBytes, second.retainedBytes); pinned.release(); assertEquals(0, second.retainedBytes)
    }
    @Test fun everyGlyphNeedsInkNotJustBackgroundOrNeighbour() {
        val layout = ink.values.single()
        for (mode in 0..3) {
            val broken = object : DesktopPainter() {
                override fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int) = when (mode) {
                    0 -> IntArray(width * height)
                    1 -> IntArray(width * height) { -1 }
                    2 -> IntArray(width * height) { color }
                    else -> super.pixels(layout.copy(operations = layout.operations.take(1)), color, left, top, width, height)
                }
            }
            assertFalse(layout.verified(broken, reading))
        }
    }
}
