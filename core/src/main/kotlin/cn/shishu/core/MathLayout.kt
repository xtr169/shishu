package cn.shishu.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class MathFace { ROMAN, VARIABLE, BOLD, SANS, MONO }

data class GlyphSize(val advance: Float, val ascent: Float, val descent: Float)

fun interface MathMetrics {
    fun measure(text: String, size: Float, face: MathFace): GlyphSize
}

sealed interface DrawOp {
    data class Glyph(val text: String, val size: Float, val face: MathFace, val left: Float, val baseline: Float,
        val bounds: GlyphSize) : DrawOp
    data class Line(val left: Float, val top: Float, val right: Float, val bottom: Float, val stroke: Float) : DrawOp
}

data class MathLayout(val width: Int, val height: Int, val baseline: Float, val operations: List<DrawOp>)

private class Box(val width: Float, val up: Float, val down: Float, val draw: (Float, Float) -> Unit) {
    val height get() = up + down
}

class MathParser private constructor(private val input: String, private val metrics: MathMetrics,
    private val checkpoint: () -> Unit) {
    companion object {
        const val MAX_UNITS = 8192
        const val MAX_NODES = 4096
        const val MAX_DEPTH = 40
        const val MAX_WIDTH = 262144
        const val MAX_HEIGHT = 8192
        private val symbols = mapOf(
            "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε",
            "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
            "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ",
            "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "ϕ",
            "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ",
            "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ",
            "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω", "infty" to "∞", "circ" to "∘", "degree" to "°",
            "angle" to "∠", "triangle" to "△", "perp" to "⊥", "parallel" to "∥", "cong" to "≅", "sim" to "∼",
            "times" to "×", "div" to "÷", "cdot" to "⋅", "cdots" to "⋯", "ldots" to "…", "dots" to "…",
            "pm" to "±", "mp" to "∓", "le" to "≤", "leq" to "≤", "leqslant" to "≤", "ge" to "≥", "geq" to "≥",
            "geqslant" to "≥", "lt" to "<", "gt" to ">", "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡",
            "in" to "∈", "notin" to "∉", "ni" to "∋", "cup" to "∪", "cap" to "∩", "subset" to "⊂",
            "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇", "setminus" to "∖", "emptyset" to "∅",
            "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨",
            "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
            "implies" to "⇒", "iff" to "⇔", "Leftrightarrow" to "⇔", "rightarrowtail" to "↣", "mapsto" to "↦",
            "because" to "∵", "therefore" to "∴", "mid" to "∣", "vert" to "|", "lvert" to "|", "rvert" to "|",
            "Vert" to "‖", "lVert" to "‖", "rVert" to "‖", "|" to "‖", "{" to "{", "}" to "}",
            "lbrack" to "[", "rbrack" to "]", "lparen" to "(", "rparen" to ")", "lbrace" to "{", "rbrace" to "}",
            "%" to "%", "#" to "#", "&" to "&", "_" to "_", "$" to "$", "prime" to "′", "partial" to "∂",
            "ast" to "∗", "star" to "⋆", "oplus" to "⊕", "otimes" to "⊗", "bullet" to "•", "colon" to ":"
        )
        private val functions = setOf("sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan",
            "log", "ln", "lg", "exp", "max", "min", "lim", "det", "gcd", "lcm", "arg", "deg", "mod")
        private val blackboard = mapOf('R' to 'ℝ', 'Z' to 'ℤ', 'C' to 'ℂ', 'Q' to 'ℚ', 'N' to 'ℕ', 'P' to 'ℙ', 'H' to 'ℍ')

        fun layout(input: String, size: Float, metrics: MathMetrics, checkpoint: () -> Unit = {}): MathLayout? {
            if (input.length !in 1..MAX_UNITS || size !in 4f..256f) return null
            return try { MathParser(input, metrics, checkpoint).parse(size) } catch (_: IllegalArgumentException) { null }
        }
    }

    private var cursor = 0
    private var nodes = 0
    private var face: MathFace? = null
    private val operations = ArrayList<DrawOp>()
    private fun peek() = input.getOrNull(cursor)
    private fun spaces() { while (peek()?.isWhitespace() == true) cursor++ }
    private fun eat(token: String): Boolean {
        if (!input.startsWith(token, cursor)) return false
        cursor += token.length
        return true
    }
    private fun step(depth: Int) {
        require(depth <= MAX_DEPTH && ++nodes <= MAX_NODES)
        if (nodes % 32 == 0) checkpoint()
    }
    private fun command(): String {
        require(eat("\\") && cursor < input.length)
        val start = cursor
        while (peek()?.let { it in 'a'..'z' || it in 'A'..'Z' } == true) cursor++
        if (start == cursor) cursor++
        return input.substring(start, cursor)
    }
    private fun literal(): String {
        spaces(); require(eat("{"))
        val start = cursor
        while (cursor < input.length && input[cursor] !in "{}\\\r\n") cursor++
        val value = input.substring(start, cursor)
        require(eat("}"))
        return value
    }
    private fun parse(size: Float): MathLayout {
        checkpoint()
        val body = grid(size, 0, null)
        val pad = max(3f, size * .19f)
        val width = ceil(body.width + pad * 2).toInt()
        val height = ceil(body.height + pad * 2).toInt()
        require(cursor == input.length && width in 1..MAX_WIDTH && height in 1..MAX_HEIGHT && width.toLong() * height <= 24_000_000)
        body.draw(pad, pad + body.up)
        require(operations.size in 1..MAX_NODES && operations.any { it is DrawOp.Glyph })
        checkpoint()
        return MathLayout(width, height, pad + body.up, operations)
    }
    private fun line(left: Float, top: Float, right: Float, bottom: Float, pen: Float) {
        operations.add(DrawOp.Line(left, top, right, bottom, max(1f, pen)))
    }
    private fun gap(width: Float) = Box(width, 0f, 0f) { _, _ -> }
    private fun glyph(text: String, size: Float, style: MathFace = MathFace.ROMAN): Box {
        val bounds = metrics.measure(text, size, style)
        require(bounds.advance > 0 && bounds.ascent > 0 && bounds.descent >= 0)
        val padding = when {
            text.length == 1 && text[0] in "+−=><≤≥≠±×÷≈∈∪∩⇒⇔⋅" -> .105f * size
            style == MathFace.VARIABLE -> .035f * size
            else -> 0f
        }
        return Box(bounds.advance + 2 * padding, bounds.ascent, bounds.descent) { left, base ->
            operations.add(DrawOp.Glyph(text, size, style, left + padding, base, bounds))
        }
    }
    private fun row(boxes: List<Box>): Box {
        if (boxes.size == 1) return boxes.single()
        return Box(boxes.fold(0f) { total, box -> total + box.width }, boxes.maxOfOrNull { it.up } ?: 0f,
            boxes.maxOfOrNull { it.down } ?: 0f) { left, base ->
            var offset = left
            for (box in boxes) { box.draw(offset, base); offset += box.width }
        }
    }
    private fun grid(size: Float, depth: Int, environment: String?): Box {
        require(depth <= MAX_DEPTH)
        val rows = mutableListOf<List<Box>>()
        do {
            val cells = mutableListOf<Box>()
            do {
                step(depth)
                cells.add(sequence(size, depth + 1))
            } while (environment != null && eat("&"))
            require(cells.size <= 32)
            rows.add(cells)
        } while (eat("\\\\"))
        if (environment != null) require(eat("\\end") && literal() == environment)
        if (rows.size == 1 && rows.first().size == 1) return rows.first().single()
        val columns = FloatArray(rows.maxOf { it.size })
        val heights = rows.map { cells ->
            cells.forEachIndexed { index, box -> columns[index] = max(columns[index], box.width) }
            cells.maxOf { it.up } + cells.maxOf { it.down }
        }
        val align = environment in listOf("aligned", "align", "align*", "split")
        val space = if (align) .08f * size else .65f * size
        val height = heights.sum() + (rows.size - 1) * size * .35f
        val up = height / 2 + .23f * size
        return Box(columns.sum() + (columns.size - 1) * space, up, height - up) { left, base ->
            var top = base - up
            rows.forEachIndexed { index, cells ->
                var offset = left
                val baseline = top + cells.maxOf { it.up }
                cells.forEachIndexed { column, cell ->
                    val slack = columns[column] - cell.width
                    cell.draw(offset + when { align && column % 2 == 0 -> slack; align || environment == "cases" -> 0f; else -> slack / 2 }, baseline)
                    offset += columns[column] + space
                }
                top += heights[index] + size * .35f
            }
        }
    }
    private fun sequence(size: Float, depth: Int, stop: Char = '}'): Box {
        val boxes = mutableListOf<Box>()
        while (true) {
            spaces()
            if (cursor == input.length || peek() == stop || peek() == '&' || input.startsWith("\\\\", cursor) ||
                input.startsWith("\\end", cursor) || input.startsWith("\\right", cursor) && input.getOrNull(cursor + 6)?.isLetter() != true) break
            val main = atom(size, depth)
            var upper: Box? = null
            var lower: Box? = null
            val small = max(4f, size * .7f)
            while (true) {
                spaces()
                when {
                    eat("^") -> { require(upper == null); upper = atom(small, depth + 1) }
                    eat("_") -> { require(lower == null); lower = atom(small, depth + 1) }
                    eat("'") -> { require(upper == null); upper = glyph("′", small) }
                    else -> break
                }
            }
            boxes.add(if (upper == null && lower == null) main else scripts(main, upper, lower, size))
        }
        return row(boxes)
    }
    private fun scripts(body: Box, upper: Box?, lower: Box?, size: Float): Box {
        val raise = max(body.up * .64f, (upper?.down ?: 0f) + size * .3f)
        val drop = max(body.down + size * .2f, (lower?.up ?: 0f) - size * .08f)
        return Box(body.width + max(upper?.width ?: 0f, lower?.width ?: 0f),
            max(body.up, upper?.let { raise + it.up } ?: 0f), max(body.down, lower?.let { drop + it.down } ?: 0f)) { left, base ->
            body.draw(left, base); upper?.draw(left + body.width, base - raise); lower?.draw(left + body.width, base + drop)
        }
    }
    private fun atom(size: Float, depth: Int): Box {
        step(depth); spaces()
        if (eat("{")) return sequence(size, depth + 1).also { require(eat("}")) }
        if (peek() != '\\') {
            val char = requireNotNull(peek())
            require(char !in "}^_&$#%" && !char.isISOControl() && !char.isSurrogate())
            cursor++
            if (char == '~') return gap(size / 3)
            return glyph(if (char == '-') "−" else char.toString(), size,
                face ?: if (char in 'a'..'z' || char in 'A'..'Z') MathFace.VARIABLE else MathFace.ROMAN)
        }
        val name = command()
        symbols[name]?.let { return glyph(it, size, face ?: MathFace.ROMAN) }
        if (name in functions) return row(listOf(glyph(name, size), gap(.12f * size)))
        return when (name) {
            "big", "bigl", "bigr", "Big", "Bigl", "Bigr", "bigg", "biggl", "biggr", "Bigg", "Biggl", "Biggr" -> {
                val half = size * when {
                    name.startsWith("Bigg") -> 1.5f
                    name.startsWith("bigg") -> 1.2f
                    name.startsWith("Big") -> .9f
                    else -> .6f
                }
                val axis = size * .24f
                wrap(gap(0f), delimiter(), ".", size, half + axis, half - axis)
            }
            "frac", "dfrac", "tfrac", "binom" -> {
                val small = max(4f, size * when (name) { "dfrac" -> 1f; "tfrac" -> .74f; else -> .88f })
                val parts = fraction(atom(small, depth + 1), atom(small, depth + 1), size, name != "binom")
                if (name == "binom") wrap(parts, "(", ")", size) else parts
            }
            "sqrt" -> {
                spaces()
                val index = if (eat("[")) sequence(max(4f, size * .55f), depth + 1, ']').also { require(eat("]")) } else null
                radical(atom(size, depth + 1), index, size)
            }
            "left" -> {
                val left = delimiter()
                val body = sequence(size, depth + 1)
                require(eat("\\right"))
                wrap(body, left, delimiter(), size)
            }
            "begin" -> {
                val environment = literal()
                require(environment in setOf("aligned", "align", "align*", "split", "gathered", "cases", "matrix", "pmatrix", "bmatrix", "vmatrix"))
                val body = grid(size, depth + 1, environment)
                when (environment) {
                    "cases" -> wrap(body, "{", ".", size)
                    "pmatrix" -> wrap(body, "(", ")", size)
                    "bmatrix" -> wrap(body, "[", "]", size)
                    "vmatrix" -> wrap(body, "|", "|", size)
                    else -> body
                }
            }
            "sum", "prod", "int", "bigcup", "bigcap" -> glyph(when (name) {
                "sum" -> "∑"; "prod" -> "∏"; "int" -> "∫"; "bigcup" -> "⋃"; else -> "⋂"
            }, size * 1.35f)
            "vec", "overrightarrow", "bar", "overline", "underline", "boxed", "hat", "widehat" -> accent(atom(size, depth + 1), size, name)
            "text", "mbox", "operatorname" -> glyph(literal(), size, MathFace.SANS)
            "mathbb" -> glyph(requireNotNull(blackboard[literal().singleOrNull()]).toString(), size)
            "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "boldsymbol" -> {
                val old = face
                face = when (name) { "mathrm" -> MathFace.ROMAN; "mathit" -> MathFace.VARIABLE; "mathsf" -> MathFace.SANS
                    "mathtt" -> MathFace.MONO; else -> MathFace.BOLD }
                atom(size, depth + 1).also { face = old }
            }
            "quad" -> gap(size); "qquad" -> gap(2 * size); " ", ";" -> gap(size * .3f); ",", ":" -> gap(size * .17f)
            "!", "displaystyle", "textstyle", "limits", "nolimits" -> gap(0f)
            else -> throw IllegalArgumentException()
        }
    }
    private fun fraction(top: Box, bottom: Box, size: Float, bar: Boolean): Box {
        require(top.width > 0 && bottom.width > 0)
        val width = max(top.width, bottom.width) + .32f * size
        val axis = size * .24f
        val space = size * .14f
        return Box(width, top.height + axis + space, bottom.height - axis + space) { left, base ->
            top.draw(left + (width - top.width) / 2, base - axis - space - top.down)
            if (bar) line(left, base - axis, left + width, base - axis, .056f * size)
            bottom.draw(left + (width - bottom.width) / 2, base - axis + space + bottom.up)
        }
    }
    private fun radical(body: Box, index: Box?, size: Float): Box {
        require(body.width > 0)
        val inset = max(0f, (index?.width ?: 0f) - .23f * size)
        val width = body.width + size * .87f + inset
        val up = body.up + .22f * size
        val lift = (body.up - body.down) / 2 + size * .14f
        return Box(width, max(up, lift + (index?.height ?: 0f)), body.down + .06f * size) { left, base ->
            val origin = left + inset
            val floor = base + body.down
            val roof = base - up + .05f * size
            val mid = (floor + roof) / 2
            val pen = size * .055f
            index?.draw(left, base - lift - index.down)
            line(origin, mid + size * .08f, origin + size * .18f, mid, pen)
            line(origin + size * .18f, mid, origin + size * .38f, floor, pen * 1.5f)
            line(origin + size * .38f, floor, origin + size * .63f, roof, pen)
            line(origin + size * .63f, roof, left + width, roof, pen)
            body.draw(origin + .73f * size, base)
        }
    }
    private fun delimiter(): String {
        spaces()
        val value = if (peek() == '\\') symbols[command()] else peek()?.toString()?.also { cursor++ }
        require(value != null && value in listOf("(", ")", "[", "]", "{", "}", "|", "‖", "."))
        return value
    }
    private fun wrap(body: Box, left: String, right: String, size: Float,
        up: Float = max(.78f * size, body.up + .05f * size), down: Float = max(.24f * size, body.down + .05f * size)): Box {
        fun side(value: String): Box {
            if (value == ".") return gap(0f)
            val width = .46f * size
            val pen = .055f * size
            return Box(width, up, down) { origin, base ->
                val top = base - up
                val height = up + down
                fun point(factor: Float) = origin + width * if (value in listOf(")", "]", "}")) 1 - factor else factor
                fun segment(start: Float, startY: Float, end: Float, endY: Float) =
                    line(point(start), top + height * startY, point(end), top + height * endY, pen)
                when (value) {
                    "|" -> segment(.5f, 0f, .5f, 1f)
                    "‖" -> { segment(.31f, 0f, .31f, 1f); segment(.69f, 0f, .69f, 1f) }
                    "[", "]" -> { segment(.85f, 0f, .26f, 0f); segment(.26f, 0f, .26f, 1f); segment(.26f, 1f, .85f, 1f) }
                    "{", "}" -> {
                        segment(.93f, 0f, .5f, .05f); segment(.5f, .05f, .5f, .44f); segment(.5f, .44f, .1f, .5f)
                        segment(.1f, .5f, .5f, .56f); segment(.5f, .56f, .5f, .95f); segment(.5f, .95f, .93f, 1f)
                    }
                    else -> {
                        var previous = .84f
                        for (index in 1..16) {
                            val fraction = index / 16f
                            val next = .84f - 2.6f * fraction * (1 - fraction)
                            segment(previous, fraction - 1f / 16, next, fraction); previous = next
                        }
                    }
                }
            }
        }
        return row(listOf(side(left), body, side(right)))
    }
    private fun accent(body: Box, size: Float, name: String): Box {
        val width = body.width + .24f * size
        val up = body.up + if (name == "underline") 0f else .32f * size
        val down = body.down + if (name in listOf("underline", "boxed")) .2f * size else 0f
        return Box(width, up, down) { left, base ->
            body.draw(left + .12f * size, base)
            val top = base - up + .15f * size
            val right = left + width
            val pen = .05f * size
            if (name == "hat" || name == "widehat") {
                line(left, top + .1f * size, left + width / 2, top - .1f * size, pen)
                line(left + width / 2, top - .1f * size, right, top + .1f * size, pen)
            } else if (name != "underline") line(left, top, right, top, pen)
            if (name == "boxed" || name == "underline") {
                val bottom = base + down - .04f * size
                line(left, bottom, right, bottom, pen)
                if (name == "boxed") { line(left, top, left, bottom, pen); line(right, top, right, bottom, pen) }
            }
            if (name == "vec" || name == "overrightarrow") {
                for (sign in listOf(-1f, 1f)) line(right - min(width, .22f * size), top + sign * .12f * size, right, top, pen)
            }
        }
    }
}
