package cn.shishu.core

enum class MathFence(val left: String, val right: String, val display: Boolean) {
    INLINE("\\(", "\\)", false), DISPLAY("\\[", "\\]", true),
    DOLLARS("$$", "$$", true), DOLLAR("$", "$", false)
}

enum class FormulaProblem(val label: String) {
    OPEN("公式缺少闭符"), RECEIVING("公式接收中"), LENGTH("公式超过单式排版长度")
}

data class ReaderFormula(val start: Int, val end: Int, val fence: MathFence, val problem: FormulaProblem?)

data class ReaderPage(val start: Int, val end: Int, internal val firstFormula: Int, internal val oversized: ReaderFormula?) {
    val hasMath get() = firstFormula >= 0
}

class LongReader private constructor(val text: String, val streaming: Boolean, val pages: List<ReaderPage>) {
    val rawCount get() = ((text.length + OutputPolicy.PAGE_CHARS - 1) / OutputPolicy.PAGE_CHARS).coerceAtLeast(1)
    val hasMath = pages.any { it.hasMath }

    fun formattedAt(offset: Int): Int {
        val found = pages.binarySearchBy(offset.coerceIn(0, text.length)) { it.start }
        return if (found >= 0) found else -found - 2
    }

    fun rawStart(index: Int): Int {
        val start = index.coerceIn(0, rawCount - 1) * OutputPolicy.PAGE_CHARS
        return if (start in 1 until text.length && text[start].isLowSurrogate() && text[start - 1].isHighSurrogate()) start + 1 else start
    }

    fun rawAt(offset: Int): Int {
        val index = (offset.coerceAtLeast(0) / OutputPolicy.PAGE_CHARS).coerceAtMost(rawCount - 1)
        return if (offset < rawStart(index)) (index - 1).coerceAtLeast(0) else index
    }

    fun formulas(page: ReaderPage): List<ReaderFormula> = when {
        !page.hasMath -> emptyList()
        page.oversized != null -> listOf(page.oversized)
        else -> buildList { scan(text, page.firstFormula, page.end, streaming, {}, ::add) }
    }

    companion object {
        const val PAGE_TARGET = OutputPolicy.PAGE_CHARS
        const val MAX_FORMULAS = 32
        const val MAX_FORMULA_UNITS = 8192

        fun index(text: String, streaming: Boolean = false, checkpoint: () -> Unit = {}): LongReader {
            val pages = mutableListOf<ReaderPage>()
            var start = 0
            var end = 0
            var firstFormula = -1
            var oversized: ReaderFormula? = null
            var count = 0
            fun finish() {
                pages.add(ReaderPage(start, end, firstFormula, oversized))
                start = end; firstFormula = -1; oversized = null; count = 0
            }
            fun plain(until: Int) {
                while (end < until) {
                    val limit = minOf(start + PAGE_TARGET, until)
                    if (limit == until) { end = until; return }
                    if (limit > end) {
                        var cut = limit
                        if (text[cut].isLowSurrogate() && text[cut - 1].isHighSurrogate() || text[cut] == '\n' && text[cut - 1] == '\r') cut--
                        var lineEnd = cut
                        while (lineEnd > end && text[lineEnd - 1] != '\n' && text[lineEnd - 1] != '\r') lineEnd--
                        end = if (lineEnd > end) lineEnd else cut
                    }
                    finish()
                }
            }
            scan(text, 0, text.length, streaming, checkpoint) { formula ->
                plain(formula.start)
                if (start < end && (formula.end - start > PAGE_TARGET || count == MAX_FORMULAS)) finish()
                if (firstFormula < 0) firstFormula = formula.start
                count++; end = formula.end
                if (end - start >= PAGE_TARGET) {
                    if (end - start > MAX_FORMULA_UNITS) oversized = formula
                    finish()
                }
            }
            plain(text.length)
            if (start < end || pages.isEmpty()) finish()
            return LongReader(text, streaming, pages)
        }

        private fun scan(text: String, from: Int, until: Int, streaming: Boolean, checkpoint: () -> Unit, emit: (ReaderFormula) -> Unit) {
            var cursor = from
            var nextCheck = from
            fun checkProgress() {
                if (cursor >= nextCheck) { checkpoint(); nextCheck = cursor + MAX_FORMULA_UNITS }
            }
            fun second() = if (cursor + 1 < until) text[cursor + 1] else '\u0000'
            while (cursor < until) {
                checkProgress()
                val fence = when (text[cursor]) {
                    '\\' -> when (second()) {
                        '(' -> MathFence.INLINE; '[' -> MathFence.DISPLAY
                        else -> { cursor += 2; continue }
                    }
                    '$' -> if (second() == '$') MathFence.DOLLARS else MathFence.DOLLAR
                    else -> { cursor++; continue }
                }
                val start = cursor
                cursor += fence.left.length
                var closed = false
                while (cursor < until) {
                    checkProgress()
                    val char = text[cursor]
                    if (char == '\n' || char == '\r') {
                        val after = cursor + if (char == '\r' && second() == '\n') 2 else 1
                        var blank = after
                        while (blank < until && (text[blank] == ' ' || text[blank] == '\t')) blank++
                        if (blank < text.length && (text[blank] == '\n' || text[blank] == '\r')) break
                        cursor = after
                    } else if (text.startsWith(fence.right, cursor) && cursor + fence.right.length <= until &&
                        !(fence == MathFence.DOLLAR && second() == '$')) {
                        cursor += fence.right.length; closed = true; break
                    } else if (char == '\\' && second() in "([" || char == '$' && fence == MathFence.DOLLAR && second() == '$') {
                        break
                    } else cursor = minOf(until, cursor + if (char == '\\') 2 else 1)
                }
                val problem = when {
                    cursor - start > MAX_FORMULA_UNITS -> FormulaProblem.LENGTH
                    closed -> null
                    streaming && cursor == text.length -> FormulaProblem.RECEIVING
                    else -> FormulaProblem.OPEN
                }
                emit(ReaderFormula(start, cursor, fence, problem))
            }
        }
    }
}

data class ReaderPosition(val offset: Int = 0, val raw: Boolean = false, val full: Boolean = false) {
    fun page(doc: LongReader) = if (raw) doc.rawAt(offset) else doc.formattedAt(offset)
    fun count(doc: LongReader) = if (raw) doc.rawCount else doc.pages.size
    fun go(doc: LongReader, index: Int): ReaderPosition {
        val page = index.coerceIn(0, count(doc) - 1)
        return copy(offset = if (raw) doc.rawStart(page) else doc.pages[page].start)
    }
    fun open() = copy(full = true, raw = false)
    fun close() = copy(full = false, raw = false)
}
