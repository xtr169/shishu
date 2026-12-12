package cn.shishu.core

import java.security.MessageDigest

@JvmInline value class ReaderSource private constructor(val digest: String) {
    companion object {
        fun of(vararg path: String?): ReaderSource {
            val hash = MessageDigest.getInstance("SHA-256")
            for (part in path) {
                val length = part?.length ?: -1
                for (shift in 3 downTo 0) hash.update((length ushr (8 * shift)).toByte())
                if (part != null) for (unit in part) {
                    hash.update((unit.code ushr 8).toByte()); hash.update(unit.code.toByte())
                }
            }
            return ReaderSource(hash.digest().joinToString("") { (256 + it.toUByte().toInt()).toString(16).substring(1) })
        }
    }
}

data class ReaderEnvironment(val width: Int, val font: Float, val foreground: Int, val background: Int,
    val density: Float = 1f, val scale: Float = 1f, val configuration: Int = 0, val typography: Int = 0,
    val rtl: Boolean = false, val edition: Int = 1)

data class ReaderKey(val source: ReaderSource, val start: Int, val revision: ReaderSource, val streaming: Boolean,
    val environment: ReaderEnvironment) {
    companion object {
        fun of(source: ReaderSource, doc: InlineDocument, row: InlineRow, environment: ReaderEnvironment) =
            ReaderKey(source, row.start, ReaderSource.of(doc.text.substring(row.start, row.end)), doc.streaming, environment)
    }
}

class ReaderBudget {
    internal var bytes = 0
    internal var slots = 0
}

class ReaderShelf(private val budget: ReaderBudget = ReaderBudget()) {
    companion object {
        const val MAX_NEIGHBOURS = 8
        const val SINGLE_BYTES = 4 * 1024 * 1024
        const val TOTAL_BYTES = 24 * 1024 * 1024
        const val METADATA_BYTES = 64 * 1024
        const val SLOT_CHARGE = 2048
        const val SCRATCH_BYTES = 2 * 1024 * 1024
    }
    internal class Slot(val key: ReaderKey) {
        var clients = 0
        var bytes = 0
        var ink: Map<Int, MathLayout>? = null
        val scroll = mutableMapOf<Int, Int>()
    }
    private val slots = LinkedHashMap<ReaderKey, Slot>(16, .75f, true)
    private var retired = false
    val retainedBytes get() = budget.bytes
    val retainedCount get() = slots.size
    private fun drop(slot: Slot) {
        slots.remove(slot.key); budget.bytes -= slot.bytes; budget.slots--
        slot.ink = null; slot.scroll.clear()
    }
    private fun evict(): Boolean {
        val oldest = slots.values.firstOrNull { it.clients == 0 } ?: return false
        drop(oldest); return true
    }
    private fun trim() {
        while (slots.values.count { it.clients == 0 } > MAX_NEIGHBOURS) if (!evict()) return
    }
    fun peek(key: ReaderKey) = slots[key]?.ink
    fun bind(key: ReaderKey): Lease? {
        if (retired || key.environment.width <= 0) return null
        val slot = slots[key] ?: run {
            if (budget.slots >= METADATA_BYTES / SLOT_CHARGE && !evict()) return null
            Slot(key).also { slots[key] = it; budget.slots++ }
        }
        slot.clients++
        return Lease(slot)
    }
    inner class Lease internal constructor(private val slot: Slot) {
        private var active = true
        val current get() = active && !retired && slots[slot.key] === slot
        private fun charge(layout: MathLayout) = 128L + layout.operations.sumOf {
            if (it is DrawOp.Glyph) 192L + it.text.length * 2 else 96L
        }
        fun publish(result: Map<Int, MathLayout>): Boolean {
            if (!current || slot.ink != null) return false
            val bytes = result.values.sumOf(::charge)
            if (bytes > SINGLE_BYTES) return false
            while (budget.bytes + bytes > TOTAL_BYTES - SCRATCH_BYTES) if (!evict()) return false
            slot.ink = result; slot.bytes = bytes.toInt(); budget.bytes += slot.bytes
            return true
        }
        fun reject(offset: Int) {
            if (!current) return
            val ink = slot.ink ?: return
            val bytes = charge(ink[offset] ?: return).toInt()
            slot.ink = ink - offset
            slot.scroll.remove(offset)
            slot.bytes -= bytes; budget.bytes -= bytes
        }
        fun horizontal(offset: Int) = if (current) slot.scroll[offset] ?: 0 else 0
        fun moved(offset: Int, pixels: Int) {
            if (current && offset in slot.ink.orEmpty() && (offset in slot.scroll || slot.scroll.size < 12))
                slot.scroll[offset] = pixels.coerceAtLeast(0)
        }
        fun release() {
            if (!active) return
            active = false
            if (slots[slot.key] !== slot) return
            slot.clients--
            if (slot.clients == 0 && (retired || slot.ink == null)) drop(slot) else trim()
        }
    }
    fun retire() {
        retired = true
        slots.values.filter { it.clients == 0 }.forEach(::drop)
    }
    fun close() {
        retired = true; slots.values.toList().forEach(::drop)
    }
}
