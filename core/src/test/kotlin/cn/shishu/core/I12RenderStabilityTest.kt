package cn.shishu.core

import org.junit.Assert.*
import org.junit.Test

class I12RenderStabilityTest {
    private val env = ReaderEnvironment(640, 296, 2f, 1f, 32f, 0x17233a, -1, 0, 0, false)
    private val text = "首段\\(A_{12}\\)\n第二行\\[B^2\\]"
    private class Pixels(override val width: Int, override val height: Int) : ReaderPixels {
        override val allocationBytes = width * height * 4
    }
    private val shelf = ReaderShelf<Pixels>()
    private fun bind(id: String, value: String = text, config: ReaderEnvironment = env, streaming: Boolean = false) =
        shelf.bind(ReaderSource.of("message", id), value, ReaderRevision.of(value, streaming), config)
    private fun fill(lease: ReaderShelf<Pixels>.Lease, value: String = text): Pixels {
        val slice = ReaderSlice.at(LongReader.index(value), lease.position)
        lease.measured(lease.turn, lease.environment.height + 64)
        val pixels = Pixels(lease.environment.width, lease.environment.height)
        assertNotNull(lease.capture(lease.turn, slice, slice.start, slice.end) { pixels })
        return pixels
    }

    @Test fun receiptRequiresActualPaintAndMeasurementAndReturnsTheSameSurface() {
        val lease = bind("A"); val slice = ReaderSlice.at(LongReader.index(text), lease.position)
        assertNull(lease.capture(0, slice, 0, text.length) { error("unmeasured") }); lease.measured(0, 360)
        assertNull(lease.capture(0, slice, -1, text.length) { error("wrong source range") })
        assertNull(lease.capture(0, slice, 0, text.length) { null }); assertNull(lease.card(0))
        val pixels = fill(lease); lease.release()
        val back = bind("A"); assertSame(pixels, back.pixels(0)); assertEquals(360, back.card(0)!!.blockHeight)
        assertTrue(back.move(0, back.position.open())); assertNull(back.pixels(1)); assertEquals(360, back.backgroundHeight)
        assertTrue(back.move(1, back.position.close())); assertSame(pixels, back.pixels(2))
        assertSame(back.revision, shelf.revision(back.source, text, false))
        assertNull(bind("B").card(0)); assertNotEquals(ReaderSource.of(null, "A", "原题"), ReaderSource.of("", "A", "原题"))
        assertNotEquals(ReaderSource.of("a:b", "c"), ReaderSource.of("a", "b:c"))
    }

    @Test fun streamClosureAppendAndEditedPrefixOnlyInvalidateTheirOwner() {
        val other = bind("stable"); val untouched = fill(other); other.release()
        val writing = bind("current", streaming = true); writing.move(0, ReaderPosition(3)); fill(writing)
        val append = bind("current", text + "新行", streaming = true)
        assertEquals(3, append.position.offset); assertNull(append.card(0)); assertFalse(writing.accepts(1)); fill(append, text + "新行")
        val finish = bind("current", text + "新行"); assertNull(finish.pixels(0)); assertEquals(3, finish.position.offset)
        val edit = bind("current", "另一道题\\(Z\\)"); assertEquals(0, edit.position.offset)
        assertSame(untouched, bind("stable").pixels(0))
    }

    @Test fun widthHeightScaleColorsAndAssetEditionNeverUseAnEarlierPicture() {
        val variants = listOf(env, env.copy(width = 720), env.copy(height = 320), env.copy(scale = 1.5f, font = 48f),
            env.copy(background = 0xff101820.toInt(), foreground = -1), env.copy(assetVersion = 2))
        for (config in variants) {
            val lease = bind("A", config = config); assertNull(lease.card(0)); fill(lease); lease.release()
            bind("A", config = config).also { assertNotNull(it.pixels(0)); it.release() }
        }
    }

    @Test fun countAndBytePressureEvictTheLeastRecentlyShownUnpinnedNeighbour() {
        fun run(config: ReaderEnvironment, capacity: Int) {
            shelf.clear()
            val pictures = (0 until capacity).map { bind("$it", config = config).run { fill(this).also { release() } } }
            val reading = bind("0", config = config); assertSame(pictures[0], reading.pixels(0))
            val extra = bind("extra", config = config); fill(extra); extra.release()
            assertEquals(capacity, shelf.pictureCount); assertTrue(shelf.pictureBytes <= ReaderShelf.TOTAL_BYTES)
            val evicted = bind("1", config = config); assertNull(evicted.card(0)); fill(evicted); evicted.release()
            assertSame(pictures[0], reading.pixels(0)); assertSame(pictures.last(), bind("${capacity - 1}", config = config).pixels(0))
        }
        run(env, 8); run(env.copy(width = 1024, height = 1024), 6)
    }

    @Test fun reservationIncludesThePaintingSurfaceAndNeverStealsDisplayedPixels() {
        val kept = (0..7).map { bind("$it").also { lease -> fill(lease) } }
        val next = bind("next"); next.measured(0, 400); val slice = ReaderSlice.at(LongReader.index(text), next.position)
        assertNull(next.capture(0, slice, 0, text.length) { error("all pinned") }); kept.last().release()
        assertNull(next.capture(0, slice, 0, text.length) {
            assertEquals(8, shelf.pictureCount); assertEquals(8 * env.width * env.height * 4, shelf.pictureBytes)
            assertNull(next.capture(0, slice, 0, text.length) { error("parallel paint") }); null
        }); assertEquals(7, shelf.pictureCount)
        val huge = bind("huge", config = env.copy(width = Int.MAX_VALUE)); huge.measured(0, 300)
        assertNull(huge.capture(0, slice, 0, text.length) { error("oversize") })
    }

    @Test fun routeClearRebindAndLongHistoryCannotResurrectAnOldTicket() {
        val first = bind("A"); fill(first); first.release()
        repeat(128) { bind("$it").release(); assertTrue(shelf.metadataCharge <= 64 * 1024) }
        val back = bind("A"); assertNull(back.card(0)); val slice = ReaderSlice.at(LongReader.index(text), back.position)
        back.measured(0, 360); assertNull(back.capture(0, slice, 0, text.length) { shelf.clear(); Pixels(640, 296) })
        assertFalse(back.accepts(0)); assertEquals(0, shelf.pictureCount); assertEquals(0, shelf.metadataCharge)
        val newSeat = bind("A"); fill(newSeat); shelf.close(); assertNull(newSeat.pixels(0)); assertFalse(newSeat.move(0, ReaderPosition(2)))
    }

    @Test fun rawAndFormattedPagesKeepDifferentRangesAndRejectPreviousScrollSamples() {
        val value = "甲".repeat(2390) + "\\[" + "x+".repeat(1600) + "Z\\]末行"; val doc = LongReader.index(value)
        val lease = bind("A", value); val second = ReaderPosition().open().go(doc, 1); assertTrue(lease.move(0, second))
        val formatted = ReaderSlice.at(doc, second); lease.observe(1, formatted, 2600)
        val raw = lease.position.copy(raw = true, full = false); assertTrue(lease.move(1, raw)); lease.observe(1, formatted, 2390)
        val plain = ReaderSlice.at(doc, raw); assertEquals(2400, plain.start); assertEquals(2390, formatted.start)
        lease.measured(2, 752); assertEquals(752, lease.plain(2, plain)!!.blockHeight); lease.release()
        val back = bind("A", value); assertEquals(raw, back.position); assertEquals(2600, back.position.offset)
        assertEquals(OutputPolicy.page(value, 1), value.substring(back.card(0)!!.slice.start, plain.end))
        assertTrue(back.move(0, back.position.open().go(doc, 2))); assertEquals(value.length, ReaderSlice.at(doc, back.position).end)
    }

    @Test fun nativeDeliveryCountsLoadsAndLayoutAndIgnoresFailedOldLayoutCallback() {
        val native = ReaderDelivery(); var loads = 0; var layouts = 0; var late: ((Boolean) -> Unit)? = null
        val base = ReaderFrame(LongReader.index(text), 0, 640, 32f, 0, ReaderSource.of("A"))
        fun show(frame: ReaderFrame) = native.show(frame, { html -> assertTrue("A_{12}" in html); loads++ }, { _, ack -> layouts++; late = ack })
        show(base); show(base.copy(doc = LongReader.index(text))); assertEquals(1, loads); assertEquals(0, layouts)
        show(base.copy(widthPx = 600)); show(base.copy(source = ReaderSource.of("B"))); late!!(false)
        assertEquals(1, layouts); assertEquals(2, loads); native.release(); show(base); assertEquals(2, loads)
    }

    @Test fun fadingRouteOnlyFinishesDisplayingItsPinnedPixelsAndSharesTheHardBudget() {
        val budget = ReaderBudget(); val old = ReaderShelf<Pixels>(budget = budget); val next = ReaderShelf<Pixels>(budget = budget)
        val rev = ReaderRevision.of(text, false); val slice = ReaderSlice.at(LongReader.index(text), ReaderPosition())
        val fading = (0..7).map { old.bind(ReaderSource.of("item", "$it", "body"), text, rev, env).also(::fill) }
        fading.last().release(); val alreadyDrawn = fading.first().pixels(0); old.retire()
        assertFalse(fading.first().accepts(0)); assertSame(alreadyDrawn, fading.first().pixels(0)); assertEquals(7, next.pictureCount)
        val arrived = next.bind(fading.first().source, text, rev, env); assertNull(arrived.card(0)); fill(arrived)
        val neighbour = next.bind(ReaderSource.of("item", "1", "answer"), text, rev, env); neighbour.measured(0, 360)
        assertNull(neighbour.capture(0, slice, 0, text.length) { error("double budget during transition") })
        old.close(); assertNull(fading.first().pixels(0)); fill(neighbour); assertEquals(2, next.pictureCount)
        assertEquals(2 * ReaderShelf.SLOT_CHARGE, next.metadataCharge); next.close(); assertEquals(0, next.pictureBytes)
    }

    @Test fun everyProjectedInkBoxNeedsForegroundNotJustAnOpaqueSheetOrANeighbouringLabel() {
        val slice = ReaderSlice.at(LongReader.index(text), ReaderPosition())
        val proof = ReaderInk.parse("[3,0,12,0,14.625,[[2,2,4,3],[8,6,10,8]]]", 12, 10, slice)!!
        assertEquals(14.625, proof.top, 0.0)
        assertFalse(proof.visible(0, -1) { _, _ -> -1 }); assertFalse(proof.visible(0, -1) { column, _ -> if (column < 4) -16777216 else -1 })
        assertTrue(proof.visible(0, -1) { _, _ -> -16777216 }); assertFalse(proof.visible(0, -1) { _, _ -> 0 })
        assertNull(ReaderInk.parse("[3,0,12,0,0,[[1,1,13,9]]]", 12, 10, slice)); assertNull(ReaderInk.parse("[3,0,999,0,0,[]]", 12, 10, slice))
    }
}
