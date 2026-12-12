package cn.shishu.core

enum class MathFence(val left: String, val right: String, val display: Boolean) {
    INLINE("\\(", "\\)", false), DISPLAY("\\[", "\\]", true), DOLLARS("$$", "$$", true), DOLLAR("$", "$", false)
}

enum class FormulaProblem { OPEN, RECEIVING, LENGTH }

data class InlineFormula(val start: Int, val end: Int, val fence: MathFence, val problem: FormulaProblem?) {
    fun body(text: String) = text.substring(start + fence.left.length, end - fence.right.length)
}

data class InlineRow(val start: Int, val end: Int, val formulas: List<InlineFormula>)

class InlineDocument(val text: String, val streaming: Boolean = false, val stride: Int = 320) {
    init { require(stride in 32..1024) }
    val count = maxOf(1, (text.length + stride - 1) / stride)
    private val checkpoints = ArrayList<Int>().apply { add(0) }
    private var lastIndex = 0
    private var lastStart = 0
    private val interval = (4096 / stride).coerceAtLeast(1)

    private fun preferred(boundary: Int): Int {
        if (boundary >= count) return text.length
        val target = boundary * stride
        val floor = target - stride / 3
        var soft = target
        for (offset in target downTo floor) {
            val previous = text[offset - 1]
            if (previous == '\n' || previous == '\r' && text[offset] != '\n') return offset
            if (soft == target && previous in "。；！？、，,; \t") soft = offset
        }
        return if (text[soft].isLowSurrogate() && text[soft - 1].isHighSurrogate() ||
            text[soft] == '\n' && text[soft - 1] == '\r') soft + 1 else soft
    }

    private fun formula(start: Int, fence: MathFence): InlineFormula {
        val limit = minOf(text.length, start + MathParser.MAX_UNITS)
        var cursor = start + fence.left.length
        var paragraph = -1
        var breaks = 0
        while (cursor < limit) {
            val char = text[cursor]
            val next = text.getOrNull(cursor + 1)
            if (text.startsWith(fence.right, cursor) && !(fence == MathFence.DOLLAR && next == '$' && paragraph >= 0)) {
                val end = cursor + fence.right.length
                return InlineFormula(start, end, fence, if (end > limit) FormulaProblem.LENGTH else null)
            }
            if (char == '\\' && (next == '(' || next == '[') || char == '$') break
            if (char == '\r' || char == '\n') {
                if (++breaks > 128) return InlineFormula(start, cursor, fence, FormulaProblem.LENGTH)
                val after = cursor + if (char == '\r' && next == '\n') 2 else 1
                var blank = after
                while (blank < limit && text[blank] in " \t") blank++
                if (paragraph < 0 && blank < limit && text[blank] in "\r\n") paragraph = cursor
                cursor = after
            } else cursor += if (char == '\\' && next != null && next !in "\r\n") 2 else 1
        }
        val problem = when {
            cursor >= limit && limit < text.length -> FormulaProblem.LENGTH
            streaming && cursor == text.length -> FormulaProblem.RECEIVING
            else -> FormulaProblem.OPEN
        }
        return InlineFormula(start, if (paragraph < 0) cursor else paragraph, fence, problem)
    }

    private fun advance(start: Int, target: Int, output: MutableList<InlineFormula>?): Int {
        if (start >= target) return start
        var cursor = start
        while (cursor < target) {
            val next = text.getOrNull(cursor + 1)
            val fence = when (text[cursor]) {
                '\\' -> when (next) {
                    '(' -> MathFence.INLINE
                    '[' -> MathFence.DISPLAY
                    else -> { cursor += if (next == '\\' || next == '$') 2 else 1; continue }
                }
                '$' -> if (next == '$') MathFence.DOLLARS else MathFence.DOLLAR
                else -> { cursor++; continue }
            }
            val token = formula(cursor, fence)
            output?.add(token)
            cursor = if (token.problem == null) token.end else minOf(token.end, target)
        }
        return cursor
    }

    @Synchronized fun row(index: Int): InlineRow {
        require(index in 0 until count)
        if (index < lastIndex || index / interval > lastIndex / interval) {
            val slot = minOf(index / interval, checkpoints.lastIndex)
            if (index < lastIndex || slot * interval > lastIndex) {
                lastIndex = slot * interval; lastStart = checkpoints[slot]
            }
        }
        val tokens = mutableListOf<InlineFormula>()
        while (lastIndex <= index) {
            val start = lastStart
            lastStart = advance(start, preferred(lastIndex + 1), if (lastIndex == index) tokens else null)
            lastIndex++
            if (lastIndex == checkpoints.size * interval) checkpoints.add(lastStart)
            if (lastIndex > index) return InlineRow(start, lastStart, tokens)
        }
        error("Invalid reader interval")
    }

    fun at(offset: Int): Int {
        require(offset in 0..text.length)
        var index = minOf(offset / stride, count - 1)
        while (index > 0 && row(index).start > offset) index--
        while (index + 1 < count && row(index).end <= offset) index++
        return index
    }
}

data class ReaderRun(val original: String, val layout: MathLayout? = null, val offset: Int)
data class ReaderBlock(val runs: List<ReaderRun>, val display: Boolean) {
    val original get() = runs.joinToString("") { it.original }
}

fun InlineDocument.blocks(row: InlineRow, width: Int, ink: Map<Int, MathLayout>): List<ReaderBlock> {
    if (row.start == row.end) return emptyList()
    val result = mutableListOf<ReaderBlock>()
    var runs = mutableListOf<ReaderRun>()
    fun flush() {
        if (runs.isNotEmpty()) result.add(ReaderBlock(runs, false))
        runs = mutableListOf()
    }
    fun newlineBefore(end: Int) = when {
        end <= 0 -> 0
        text[end - 1] == '\r' -> 1
        text[end - 1] != '\n' -> 0
        end >= 2 && text[end - 2] == '\r' -> 2
        else -> 1
    }
    var cursor = row.start
    fun plain(until: Int, lineEnd: Boolean) {
        val end = if (lineEnd && cursor < until) until - newlineBefore(until) else until
        while (cursor < end) {
            var cut = if (end - cursor <= stride + stride / 3 + 2) end else cursor + stride
            if (cut < end && (text[cut].isLowSurrogate() || text[cut] == '\n' && text[cut - 1] == '\r')) cut++
            val edge = if (cut < end) cut - newlineBefore(cut) else cut
            runs.add(ReaderRun(text.substring(cursor, edge).replace("\r\n", "\n").replace('\r', '\n'), offset = cursor))
            cursor = cut
            if (cut < end) flush()
        }
        if (end < until && runs.isEmpty()) runs.add(ReaderRun("", offset = end))
        cursor = until
    }
    for (token in row.formulas) {
        val formula = ink[token.start] ?: continue
        val display = token.fence.display || formula.width + 2 > width || token.body(text).any { it == '\n' || it == '\r' }
        plain(token.start, display)
        val run = ReaderRun(text.substring(token.start, token.end), formula, token.start)
        cursor = token.end
        if (display) {
            flush(); result.add(ReaderBlock(listOf(run), true))
            if (cursor < row.end && text[cursor] in "\n\r") {
                cursor += if (text.startsWith("\r\n", cursor)) 2 else 1
                if (cursor == text.length) runs.add(ReaderRun("", offset = cursor))
            }
        } else runs.add(run)
    }
    plain(row.end, row.end < text.length)
    flush()
    return result
}
