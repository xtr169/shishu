package cn.shishu.core

import java.security.MessageDigest
import java.lang.ref.WeakReference

private fun MessageDigest.units(text: String, end: Int) {
    val buffer = ByteArray(minOf(end, 2048) * 2)
    var offset = 0
    while (offset < end) {
        val count = minOf(end - offset, buffer.size / 2)
        for (index in 0 until count) {
            val code = text[offset + index].code
            buffer[index * 2] = (code ushr 8).toByte(); buffer[index * 2 + 1] = code.toByte()
        }
        update(buffer, 0, count * 2); offset += count
    }
}

private fun MessageDigest.finish() = digest().joinToString("") { (256 + it.toUByte().toInt()).toString(16).substring(1) }
private fun fingerprint(text: String, end: Int = text.length) = MessageDigest.getInstance("SHA-256").run { units(text, end); finish() }

@JvmInline value class ReaderSource private constructor(val digest: String) {
    companion object {
        fun of(vararg path: String?): ReaderSource {
            val hash = MessageDigest.getInstance("SHA-256")
            for (part in path) {
                val length = part?.length ?: -1
                for (shift in 3 downTo 0) hash.update((length ushr (8 * shift)).toByte())
                if (part != null) hash.units(part, length)
            }
            return ReaderSource(hash.finish())
        }
    }
}

@ConsistentCopyVisibility data class ReaderRevision private constructor(val sha256: String, val streaming: Boolean) {
    internal fun stage(receiving: Boolean) = if (streaming == receiving) this else copy(streaming = receiving)
    companion object { fun of(text: String, streaming: Boolean) = ReaderRevision(fingerprint(text), streaming) }
}

data class ReaderEnvironment(val width: Int, val height: Int, val density: Float, val scale: Float, val font: Float,
    val foreground: Int, val background: Int, val configuration: Int, val typography: Int, val rtl: Boolean,
    val readerFormat: Int = 1, val assetVersion: Int = 1, val maxBlockHeight: Int = Int.MAX_VALUE,
    val locales: Int = 0, val fontWeight: Int = 0) {
    init { require(width > 0 && height > 0) }
}

data class ReaderSlice(val page: Int, val count: Int, val start: Int, val end: Int, val formula: Boolean, val hasMath: Boolean) {
    companion object {
        fun at(doc: LongReader, position: ReaderPosition): ReaderSlice {
            val index = position.page(doc)
            val page = doc.pages[doc.formattedAt(position.offset)]
            val start = if (position.raw) doc.rawStart(index) else page.start
            val end = if (!position.raw) page.end else if (index + 1 == doc.rawCount) doc.text.length else doc.rawStart(index + 1)
            return ReaderSlice(index, position.count(doc), start, end, !position.raw && page.hasMath, doc.hasMath)
        }
    }
}

interface ReaderPixels { val width: Int; val height: Int; val allocationBytes: Int }
data class ReaderCard(val slice: ReaderSlice, val position: ReaderPosition, val blockHeight: Int, val first: Int, val end: Int)

class ReaderBudget {
    internal var slots = 0
    internal var pictures = 0
    internal var bytes = 0
    internal var reserved = 0
}

class ReaderShelf<P : ReaderPixels>(private val allowPictures: Boolean = true, private val budget: ReaderBudget = ReaderBudget()) {
    companion object {
        const val MAX_PICTURES = 8
        const val SINGLE_BYTES = 4 * 1024 * 1024
        const val TOTAL_BYTES = 24 * 1024 * 1024
        const val SLOT_CHARGE = 2048
        const val METADATA_BYTES = 64 * 1024
    }

    internal inner class Slot(val source: ReaderSource, var revision: ReaderRevision, var env: ReaderEnvironment) {
        var owner: Lease? = null
        var position = ReaderPosition()
        var prefix: String? = null
        var provedOffset = -1
        var inputHint: WeakReference<String>? = null
        var blockHeight = 0
        var card: ReaderCard? = null
        var pixels: P? = null
        fun invalidate() { pixels?.let { budget.pictures--; budget.bytes -= it.allocationBytes }; card = null; pixels = null }
    }

    private val slots = LinkedHashMap<ReaderSource, Slot>(32, .75f, true)
    private var epoch = 0L
    private var closed = false
    private var retiring = false
    private var modal: Lease? = null
    val metadataCharge get() = budget.slots * SLOT_CHARGE
    val pictureCount get() = budget.pictures + if (budget.reserved > 0) 1 else 0
    val pictureBytes get() = budget.bytes + budget.reserved

    private fun forget(slot: Slot) {
        if (slots.remove(slot.source, slot)) { slot.invalidate(); slot.inputHint?.clear(); budget.slots-- }
    }
    fun retire() {
        retiring = true
        slots.values.filter { it.owner == null }.forEach(::forget)
    }

    fun revision(source: ReaderSource, text: String, streaming: Boolean): ReaderRevision = slots[source]
        ?.takeIf { it.inputHint?.get() === text }?.revision?.stage(streaming) ?: ReaderRevision.of(text, streaming)

    fun bind(source: ReaderSource, text: String, revision: ReaderRevision, env: ReaderEnvironment): Lease {
        val slot = slots[source] ?: Slot(source, revision, env).also { fresh ->
            if (!closed && !retiring) {
                if (metadataCharge == METADATA_BYTES) slots.values.firstOrNull { it.owner == null }?.let(::forget)
                if (metadataCharge < METADATA_BYTES) { slots[source] = fresh; budget.slots++ }
            }
        }
        slot.owner?.release()
        if (slot.revision != revision) {
            val offset = slot.position.offset
            if (offset > text.length || offset > 0 && slot.prefix != fingerprint(text, offset)) {
                slot.position = slot.position.copy(offset = 0); slot.provedOffset = -1; slot.prefix = null
            }
            slot.revision = revision; slot.invalidate()
        }
        if (slot.env != env) { slot.env = env; slot.invalidate(); slot.blockHeight = 0 }
        if (slot.inputHint?.get() !== text) slot.inputHint = WeakReference(text)
        return Lease(slot, text, epoch).also {
            slot.owner = it
            if (slot.position.full) {
                if (modal == null) modal = it else slot.position = slot.position.close()
            }
        }
    }

    inner class Lease internal constructor(private val slot: Slot, private var text: String?, private val issued: Long) {
        val source get() = slot.source
        val environment get() = slot.env
        val revision get() = slot.revision
        val position get() = slot.position
        val backgroundHeight get() = slot.blockHeight
        var turn = 0L
            private set
        private var measuredTurn = -1L
        private fun bound(ticket: Long) = !closed && issued == epoch && slot.owner === this && ticket == turn
        fun accepts(ticket: Long) = !retiring && bound(ticket)
        fun card(ticket: Long) = slot.card?.takeIf { bound(ticket) && it.position == position }
        fun pixels(ticket: Long): P? = if (card(ticket) != null) slots[source]?.pixels else null
        fun mayCapture(ticket: Long) = allowPictures && accepts(ticket) && !position.full && slot.card == null &&
            environment.width <= SINGLE_BYTES / 4 / environment.height && slots[source] === slot
        fun move(ticket: Long, next: ReaderPosition): Boolean {
            if (!accepts(ticket) || next.offset !in 0..(text?.length ?: 0) || next.full && modal != null && modal !== this) return false
            modal = if (next.full) this else modal.takeUnless { it === this }
            if (!next.full && slot.card?.position != next) slot.invalidate()
            slot.position = next; turn++; return true
        }
        fun observe(ticket: Long, slice: ReaderSlice, offset: Int) {
            if (accepts(ticket) && position.full && !position.raw && offset in slice.start until slice.end) slot.position = position.copy(offset = offset)
        }
        fun measured(ticket: Long, height: Int) {
            if (accepts(ticket) && !position.full && height > 0) { slot.blockHeight = height; measuredTurn = ticket }
        }
        fun plain(ticket: Long, slice: ReaderSlice): ReaderCard? {
            if (!accepts(ticket) || position.full || slice.formula || measuredTurn != ticket || slots[source] !== slot) return null
            return publish(slice, slice.start, slice.end)
        }
        private fun publish(slice: ReaderSlice, first: Int, end: Int) = ReaderCard(slice, position, backgroundHeight, first, end).also {
            slot.card = it; slots[source]
        }
        fun capture(ticket: Long, slice: ReaderSlice, first: Int, end: Int, paint: () -> P?): ReaderCard? {
            if (!mayCapture(ticket) || !slice.formula || measuredTurn != ticket ||
                first !in slice.start until slice.end || end !in (first + 1)..slice.end || position.offset !in first until end ||
                budget.reserved != 0) return null
            val env = environment
            val needed = env.width * env.height * 4
            while (pictureCount >= MAX_PICTURES || pictureBytes > TOTAL_BYTES - needed) {
                val oldest = slots.values.firstOrNull { it.owner == null && it.pixels != null } ?: return null
                oldest.invalidate()
            }
            budget.reserved = needed
            try {
                val made = paint() ?: return null
                if (!accepts(ticket) || made.width != env.width || made.height != env.height || made.allocationBytes !in 1..needed) return null
                budget.reserved = 0; slot.pixels = made; budget.bytes += made.allocationBytes; budget.pictures++
                return publish(slice, first, end)
            } finally { budget.reserved = 0 }
        }
        fun release() {
            if (slot.owner === this) {
                if (!retiring && issued == epoch && position.offset > 0 && slot.provedOffset != position.offset) {
                    slot.prefix = text?.let { fingerprint(it, position.offset) }; slot.provedOffset = position.offset
                }
                if (position.offset == 0) { slot.prefix = null; slot.provedOffset = -1 }
                slot.owner = null
                if (modal === this) modal = null
                if (retiring) forget(slot)
            }
            text = null
        }
    }

    fun clear() {
        epoch++; modal = null
        val removed = slots.values.toList(); slots.clear(); budget.slots -= removed.size
        removed.forEach { it.owner?.release(); it.invalidate(); it.inputHint?.clear() }
    }
    fun close() { closed = true; clear() }
}
