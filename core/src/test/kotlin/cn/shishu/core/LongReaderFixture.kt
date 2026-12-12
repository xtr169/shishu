package cn.shishu.core

import kotlinx.serialization.json.*
import java.io.File

object LongReaderFixture {
    @JvmStatic fun main(args: Array<String>) {
        val output = File(args.single()).apply { mkdirs() }
        val wide = "\\(\\alpha+\\mathbb{R}+" + "x_{12}+".repeat(45) + "\\boxed{\\Omega}\\)"
        val tall = "\\[\\begin{aligned}A&=\\frac{\\sqrt{p^{2}+1}}{\\dfrac{1}{q}}\\\\B&=\\sqrt{\\frac{r}{s^{2}}}\\end{aligned}\\]"
        val mixed = "首行标记甲\n" + "检验符号，取有限点。\n".repeat(45) + wide + "\n" + tall + "\n" + "代回并检查端点。\n".repeat(55) + "末行标记乙"
        check(mixed.length < OutputPolicy.PAGE_CHARS)
        val cross = "跨页首记" + "甲".repeat(2385) + "\\[" + "x+".repeat(120) + "\\Omega\\]跨页末记"
        val errors = "错误首记\n\\(\\unknownFixture{a}\\)\n\\(\\def\\again{\\again}\\again\\)\n" +
            "\\[" + "x^2+".repeat(440) + "1\\]\n\\[\\rule{40000px}{1pt}\\]\n\\[\\rule{1pt}{9000px}\\]\n\\(x+1\\)\n错误末记"
        val streaming = "流式首记\n\\(x+1\\)\n\\[a+"
        val tower = "高式首记\n\\[\\begin{aligned}T&=\\sqrt{u}\\\\" +
            "c&=\\frac{1}{1+x}\\\\".repeat(25) + "Z&=\\frac{1}{v}\\end{aligned}\\]\n高式末记"
        val cases = listOf(Triple("mixed", mixed, false), Triple("cross", cross, false), Triple("errors", errors, false),
            Triple("streaming", streaming, true), Triple("final", streaming + "b\\]\n终态末记", false),
            Triple("tower", tower, false),
            Triple("oversized", "巨式首记\\[" + "x".repeat(20000) + "\\]\\(y\\)\n巨式末记", false))
        val manifest = buildJsonObject {
            for ((name, text, receiving) in cases) {
                val doc = LongReader.index(text, receiving)
                put(name, buildJsonArray {
                    doc.pages.forEachIndexed { index, page ->
                        val frame = ReaderFrame(doc, index, 640, 32f, 0x17233a)
                        val file = "$name-$index.html"
                        File(output, file).writeText(ReaderHtml.document(frame, 1, page.start))
                        add(buildJsonObject {
                            put("file", file); put("start", page.start); put("end", page.end)
                            put("narrowLarge", ReaderHtml.layout(frame.copy(fontPx = 74f), 1, 2, page.start))
                            put("wideLarge", ReaderHtml.layout(frame.copy(widthPx = 1440, fontPx = 74f), 1, 3, page.start))
                            put("wideNormal", ReaderHtml.layout(frame.copy(widthPx = 1440), 1, 4, page.start))
                        })
                    }
                })
            }
        }
        File(output, "manifest.json").writeText(manifest.toString())
    }
}
