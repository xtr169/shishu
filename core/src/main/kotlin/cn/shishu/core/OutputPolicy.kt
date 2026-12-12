package cn.shishu.core

/** Bytes of UTF-8, never an estimate of tokens. Input/tool/domain limits remain independent. */
object OutputPolicy {
    const val TEXT_BYTES = 4 * 1024 * 1024
    const val WIRE_BYTES = 64L * 1024 * 1024
    const val EVENT_BYTES = 32L * 1024 * 1024
    const val ARTIFACT_BYTES = 26L * 1024 * 1024 // JSON escaping can expand visible text sixfold.
    const val CONTEXT_CHARS = 80_000
    const val PAGE_CHARS = 2400
    const val RECORD_CHARS = 24_000
    const val CHECKPOINT_SMALL_MS = 1500L
    const val CHECKPOINT_LARGE_MS = 15_000L
    fun bytes(text: CharSequence): Long {
        var n = 0L; var i = 0
        while (i < text.length) {
            val c = text[i++]
            n += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                c.isHighSurrogate() && i < text.length && text[i].isLowSurrogate() -> { i++; 4 }
                c.isSurrogate() -> 1 // UTF-8 encoder replacement for malformed UTF-16.
                else -> 3
            }
        }
        return n
    }
    internal fun invalidUnicode(text: CharSequence): Int? {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= text.length || !text[i + 1].isLowSurrogate()) return i
                i++
            } else if (c.isLowSurrogate()) return i
            i++
        }
        return null
    }
    fun validText(text: String) = text.length <= TEXT_BYTES && invalidUnicode(text) == null && bytes(text) <= TEXT_BYTES
    fun requireText(text: String) { require(validText(text)) { "可见正文含不完整Unicode或超过4 MiB UTF-8安全上限，内容不完整" } }
    fun requireArtifact(text: String) { require(bytes(text) <= ARTIFACT_BYTES) { "阶段数据超过26 MiB安全上限" } }
    fun prefixEnd(text: CharSequence, maxBytes: Long): Int {
        var i = 0; var n = 0L
        while (i < text.length) {
            val c = text[i]; val count = if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            val size = if (count == 2) 4 else if (c.code < 0x80 || c.isSurrogate()) 1 else if (c.code < 0x800) 2 else 3
            if (n + size > maxBytes) break
            n += size; i += count
        }
        return i
    }
    fun pageStart(text: String, index: Int): Int {
        val cut = (index.toLong() * PAGE_CHARS).coerceIn(0, text.length.toLong()).toInt()
        if (cut !in 1 until text.length) return cut
        return if (text[cut].isLowSurrogate() && text[cut - 1].isHighSurrogate() || text[cut] == '\n' && text[cut - 1] == '\r') cut + 1 else cut
    }
    fun page(text: String, index: Int): String = text.substring(pageStart(text, index), pageStart(text, index.coerceAtMost(Int.MAX_VALUE - 1) + 1))
}

/** Snapshots are emitted at a bounded rate; errors always flush the exact received prefix. */
internal class VisibleOutput(private val onSnapshot: (String) -> Unit, private val limit: Int = OutputPolicy.TEXT_BYTES,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val text = StringBuilder()
    private var bytes = 0L; private var last = 0L; private var emittedLength = -1
    private var pendingHigh = ""
    fun append(delta: String) {
        var value = pendingHigh + delta; pendingHigh = ""
        if (value.lastOrNull()?.isHighSurrogate() == true) { pendingHigh = value.takeLast(1); value = value.dropLast(1) }
        val invalid = OutputPolicy.invalidUnicode(value)
        if (invalid != null) value = value.substring(0, invalid)
        val end = OutputPolicy.prefixEnd(value, limit - bytes)
        text.append(value, 0, end); bytes += OutputPolicy.bytes(value.subSequence(0, end))
        if (end != value.length) { flush(); throw ProviderFailure("可见输出达到4 MiB UTF-8安全上限；已保留接收部分，内容不完整") }
        if (invalid != null) { flush(); throw ProviderFailure("模型正文包含无效Unicode；已保留有效部分，内容不完整") }
        val interval = if (text.length < 80_000) 700 else 3000
        if (clock() - last >= interval) flush()
    }
    fun flush() { if (text.length != emittedLength) { onSnapshot(text.toString()); emittedLength = text.length; last = clock() } }
    fun value(): String {
        if (pendingHigh.isNotEmpty()) throw ProviderFailure("模型正文Unicode字符尚未接收完整；已保留有效部分，内容不完整")
        return text.toString()
    }
    val isEmpty get() = text.isEmpty()
}
