package cn.shishu.core

data class ReaderFrame(val doc: LongReader, val page: Int, val widthPx: Int, val fontPx: Float, val color: Int,
    val source: ReaderSource? = null, val revision: ReaderRevision = doc.revision, val heightPx: Int = 0,
    val anchor: Int = 0, val full: Boolean = false, val background: Int = 0) {
    init { require(widthPx > 0 && fontPx.isFinite() && fontPx > 0f) }
    fun sameDocument(other: ReaderFrame?) = other != null && source == other.source && revision == other.revision &&
        page == other.page && color == other.color && full == other.full && background == other.background &&
        doc.pages[page].start == other.doc.pages[page].start && doc.pages[page].end == other.doc.pages[page].end
    fun sameViewport(other: ReaderFrame?) = sameDocument(other) && other != null && widthPx == other.widthPx &&
        heightPx == other.heightPx && fontPx == other.fontPx && anchor == other.anchor
}

class ReaderGeneration {
    var frame: ReaderFrame? = null
        private set
    private var generation = 0L
    private var released = false

    fun bind(next: ReaderFrame): Long? {
        if (released || next.sameViewport(frame)) return null
        frame = next
        return ++generation
    }
    fun accepts(ticket: Long) = !released && generation == ticket
    fun release() { released = true; frame = null }
}

class ReaderDelivery {
    private val gate = ReaderGeneration()
    var edition = 0L
        private set
    var ticket = 0L
        private set
    fun accepts(issued: Long) = gate.accepts(issued)
    fun show(frame: ReaderFrame, load: (String) -> Unit, layout: (String, (Boolean) -> Unit) -> Unit) {
        val previous = gate.frame
        val issued = gate.bind(frame) ?: return
        ticket = issued
        fun document() {
            edition = issued
            load(ReaderHtml.document(frame, issued, frame.anchor))
        }
        if (!frame.sameDocument(previous)) document() else layout(ReaderHtml.layout(frame, edition, issued, frame.anchor)) { applied ->
            if (!applied && accepts(issued)) document()
        }
    }
    fun release() = gate.release()
}

object ReaderHtml {
    const val BASE = "https://appassets.androidplatform.net/assets/math/"
    private val static = setOf("katex.min.js", "katex.min.css", "reader.js", "reader.css")
    private val font = Regex("fonts/KaTeX_[A-Za-z0-9_-]+\\.woff2")
    fun asset(method: String, url: String): String? {
        if (method != "GET" || !url.startsWith(BASE)) return null
        return url.substring(BASE.length).takeIf { it in static || font.matches(it) }
    }

    fun layout(frame: ReaderFrame, edition: Long, ticket: Long, anchor: Int) =
        "window.readerLayout && window.readerLayout($edition,$ticket,${frame.widthPx},${frame.fontPx},$anchor)"

    fun document(frame: ReaderFrame, edition: Long, anchor: Int): String = buildString {
        val doc = frame.doc
        val page = doc.pages[frame.page]
        append("""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'"><link rel="stylesheet" href="katex.min.css"><link rel="stylesheet" href="reader.css"><script defer src="katex.min.js"></script><script defer src="reader.js"></script></head>""")
        val color = (frame.color and 0xffffff).toString(16).padStart(6, '0')
        append("""<body style="color:#$color" data-edition="$edition" data-width="${frame.widthPx}" data-font="${frame.fontPx}" data-full="${frame.full}" data-anchor="$anchor"><main id="content">""")
        var offset = page.start
        fun plain(end: Int) {
            if (offset < end) {
                append("<span class=\"plain\" data-start=\"$offset\" data-end=\"$end\">")
                escaped(doc.text, offset, end); append("</span>")
            }
        }
        for (formula in doc.formulas(page)) {
            plain(formula.start)
            val first = doc.rawAt(formula.start) + 1
            val last = doc.rawAt(formula.end - 1) + 1
            val raw = if (first == last) "原文第 $first 页" else "原文第 $first–$last 页"
            val block = if (formula.fence.display) " display" else ""
            append("""<span class="formula$block" data-start="${formula.start}" data-end="${formula.end}" data-raw="$raw">""")
            if (formula.problem == null) {
                append("<span class=\"tex\" hidden>")
                escaped(doc.text, formula.start + formula.fence.left.length, formula.end - formula.fence.right.length)
                append("</span>")
            }
            append("<span class=\"notice\">${formula.problem?.label ?: "公式尚未排版"}（$raw）</span></span>")
            offset = formula.end
        }
        plain(page.end); append("</main></body></html>")
    }

    private fun StringBuilder.escaped(text: String, start: Int, end: Int) {
        for (index in start until end) when (val char = text[index]) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;")
            '\'' -> append("&#39;"); '\r' -> append("&#13;"); else -> append(char)
        }
    }
}
