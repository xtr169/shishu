package cn.shishu.core

import kotlin.math.roundToInt

object InlineReaderProbe {
    private val painter = DesktopPainter()
    private val source = ReaderSource.of("synthetic", "probe")
    private val question = InlineDocument("首问甲：\\(x_1=\\frac{1}{\\sqrt2}\\)\n二、求\\(x^2\\)\n三、证明。")
    private val wide = "\\(\\alpha+\\mathbb{R}+" + "x_{12}+".repeat(45) + "\\boxed{\\Omega}\\)"
    private val aligned = "\\[\\begin{aligned}A&=\\frac{\\sqrt{p^{2}+1}}{\\dfrac{1}{q}}\\\\B&=\\sqrt{\\frac{r}{s^{2}}}\\end{aligned}\\]"
    private val long = InlineDocument("开头\n" + "检验符号，取有限点。\r\n".repeat(89) + wide + "\n" + aligned +
        "\n" + "代回并检查端点。\n".repeat(92) + "末行标记乙")

    private fun ink(frame: DesktopFrame, left: Int, top: Int, right: Int, bottom: Int): Int {
        var count = 0
        for (row in maxOf(0, top) until minOf(frame.height, bottom)) for (column in maxOf(0, left) until minOf(frame.width, right))
            if (frame.pixels[row * frame.width + column] ushr 24 > 72) count++
        return count
    }

    private fun fraction(env: ReaderEnvironment, layout: MathLayout) {
        val pixels = painter.pixels(layout, env.foreground, 0, 0, layout.width, layout.height)
        val frame = DesktopFrame(layout.width, layout.height, pixels, emptyList())
        val rules = layout.operations.filterIsInstance<DrawOp.Line>()
        check(rules.size == 5)
        val bar = rules.first(); val left = bar.left.toInt(); val right = bar.right.toInt(); val axis = bar.top.roundToInt()
        check(ink(frame, left, axis - 1, right, axis + 2) >= right - left - 2)
        check(ink(frame, left, 0, right, axis - 2) > 8 && ink(frame, left, axis + 2, right, frame.height) > 20)
        val roof = rules.last()
        check(roof.top > axis && ink(frame, roof.left.toInt(), roof.top.toInt() - 1, roof.right.toInt(), roof.top.toInt() + 2) >= roof.right - roof.left - 2)
        check(frame.marks(0, 1) == 0 && frame.marks(frame.height - 1) == 0)
    }

    private data class Screen(val first: DesktopFrame, val math: Int, val terminal: Boolean, val next: Boolean, val distance: Int)

    private fun inspect(env: ReaderEnvironment, screen: Screen, expected: DesktopFrame) {
        check(screen.first.marks(0, 160) > 100 && screen.first.pixels.contentEquals(expected.pixels))
        check(screen.math == 4 && screen.terminal && screen.next && screen.distance > 2000)
        check(ink(screen.first, 0, 0, env.font.toInt() * 3, screen.first.baselines.first() + 2) > 60)
    }

    private fun runViewport(env: ReaderEnvironment) {
        val shelf = ReaderShelf()
        val row = question.row(0)
        val key = ReaderKey.of(source, question, row, env)
        val lease = shelf.bind(key)!!
        val verified = question.typeset(row, env, painter)
        check(verified.size == 2 && lease.publish(verified))
        fraction(env, verified.values.first())
        val start = question.blocks(row, env.width, verified).single()
        check(!start.display && start.runs.count { it.layout != null } == 2)
        fun draw(block: ReaderBlock) = painter.frame(block, env.width, env.font, color = env.foreground)
        val first = draw(start)
        check(first.baselines.size >= 3 && first.marks(first.baselines.last() - 12) > 0)
        val raw = draw(question.blocks(row, env.width, emptyMap()).single())
        check(!first.pixels.contentEquals(raw.pixels))
        lease.release()
        val hit = shelf.peek(key)!!
        val hot = draw(question.blocks(row, env.width, hit).single())
        check(hot.height == first.height && hot.pixels.contentEquals(first.pixels))
        check(shelf.peek(key.copy(environment = env.copy(width = env.width + 1))) == null)
        val changed = InlineDocument("新题：\\(y^3\\)")
        val other = changed.row(0)
        check(shelf.peek(ReaderKey.of(source, changed, other, env)) == null)
        val wrong = draw(changed.blocks(other, env.width, changed.typeset(other, env, painter)).single())
        var terminal = false
        var next = false
        var distance = 0
        var math = verified.size
        var wideWidth = 0
        val viewport = 210
        for (doc in listOf(long, InlineDocument("下一条丙"))) for (index in 0 until doc.count) {
            val current = doc.row(index)
            val ink = doc.typeset(current, env, painter)
            math += ink.size
            for (block in doc.blocks(current, env.width, ink)) {
                val frame = draw(block)
                if (block.original == wide) {
                    check(block.display)
                    val layout = block.runs.single().layout!!
                    wideWidth = layout.width
                    val end = painter.frame(block, env.width, env.font, layout.width - env.width, env.foreground)
                    check(layout.width > 3 * env.width && !frame.pixels.contentEquals(end.pixels))
                    check(ink(frame, 0, 0, env.font.toInt(), frame.height) > 20)
                    check(ink(end, env.width - env.font.toInt(), 0, env.width, end.height) > 20)
                }
                if (block.original == aligned) {
                    check(block.display && frame.height > env.font * 4)
                    check(frame.marks(0, 8) == 0 && frame.marks(frame.height - 8) == 0)
                    check(frame.marks(8, frame.height / 2) > 40 && frame.marks(frame.height / 2) > 40)
                }
                var offset = 0
                while (true) {
                    val end = minOf(offset + viewport, frame.height)
                    if (frame.baselines.last() in offset until end && frame.marks(maxOf(offset, frame.baselines.last() - 12), end) > 12) {
                        if (index > 0 && block.original.endsWith("末行标记乙")) terminal = true
                        if (terminal && block.original == "下一条丙") next = true
                    }
                    if (end == frame.height) break
                    offset += viewport - 32
                }
                distance += frame.height
            }
        }
        val observed = Screen(first, math, terminal, next, distance)
        inspect(env, observed, hot)
        check(wideWidth > 0)
        val blank = DesktopFrame(first.width, first.height, IntArray(first.pixels.size), first.baselines)
        for (negative in listOf(observed.copy(first = blank), observed.copy(terminal = false, next = false, distance = first.height),
            observed.copy(first = raw, math = 0), observed.copy(first = wrong))) {
            check(runCatching { inspect(env, negative, hot) }.isFailure)
        }
        shelf.close()
        println("INLINE viewport=${env.width} font=${env.font} firstInk=${first.marks(0, 160)} distance=$distance wide=$wideWidth math=$math terminal=$terminal next=$next hot=true rejected=4")
    }

    @JvmStatic fun main(args: Array<String>) {
        runViewport(reading)
        runViewport(reading.copy(width = 224, font = 36f, foreground = 0xffe9f2ff.toInt(), background = 0xff121827.toInt()))
        val doc = InlineDocument("前\\(x\\)中\\(\\unknown{a}\\)后\\(z\\)末")
        val row = doc.row(0)
        val broken = object : DesktopPainter() {
            override fun pixels(layout: MathLayout, color: Int, left: Int, top: Int, width: Int, height: Int): IntArray {
                if (layout.operations.filterIsInstance<DrawOp.Glyph>().first().text == "x") return IntArray(width * height)
                return super.pixels(layout, color, left, top, width, height)
            }
        }
        val result = doc.typeset(row, reading, broken)
        val block = doc.blocks(row, 360, result).single()
        check(block.original == doc.text && result.keys.single() == doc.text.lastIndexOf("\\("))
        check(block.runs.first().original.contains("\\unknown") && painter.frame(block, 360, 24f).marks() > 80)
        val tall = InlineDocument("\\[\\begin{aligned}T&=\\sqrt{u}\\\\" + "c&=\\frac{1}{1+x}\\\\".repeat(25) + "Z&=\\frac{1}{v}\\end{aligned}\\]")
        val tower = tall.typeset(tall.row(0), reading, painter).values.single()
        check(tower.height > 1000 && tower.verified(painter, reading))
        println("INLINE fallback=local tall=${tower.height} offline=desktop")
    }
}
