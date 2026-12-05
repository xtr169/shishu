package cn.shishu.core

data class MathAudit(val warnings: List<String>) { val label get() = if (warnings.isEmpty()) "规则未发现明显问题，仍待人工核验" else "待核验：" + warnings.joinToString("；") }
object MathPolicy {
    private val banned = listOf("洛必达", "泰勒", "积分", "罗尔", "拉格朗日中值", "柯西中值", "极限")
    fun scan(text: String): MathAudit {
        val warnings = linkedSetOf<String>()
        for (clause in text.splitToSequence(Regex("[。；;\\n，,]"))) {
            for (word in banned) if (word in clause) {
                val negated = Regex("(禁止|不得|不能|不应|不要|避免|无需|不再|不)(使用|采用|用|依赖|涉及)?[^。；，]{0,8}${Regex.escape(word)}|${Regex.escape(word)}.{0,5}(不适用|不可用|不采用)")
                if (!negated.containsMatchIn(clause)) warnings += "可能使用超纲方法：$word"
            }
        }
        if (Regex("趋向|趋于|足够大.{0,4}显然|无穷大").containsMatchIn(text)) warnings += "检查是否以趋势替代合法有限取点"
        if ("零点存在定理" in text && (!text.contains("连续") || !(text.contains("异号") || text.contains("<0") && text.contains(">0") || text.contains("< 0") && text.contains("> 0")))) warnings += "零点存在的连续性/异号证据未完整表述"
        if ("零点存在定理" in text && "唯一" in text && !(text.contains("单调") || text.contains("反证"))) warnings += "唯一性需要单独证明"
        return MathAudit(warnings.distinct())
    }
}

object Prompts {
    const val VERSION = "2026-12-method-observations"
    private fun read(name: String) = requireNotNull(Prompts::class.java.getResourceAsStream("/prompts/$name.md")) { "提示词资源缺失" }.bufferedReader().use { it.readText() }
    fun automaticAnalysis(methods: Boolean = false): String = read("base") + "\n\n" + read("auto_analysis") + "\n\n" + read("knowledge") +
        if (methods) "\n\n" + read("method_observations") else ""
    fun forTask(task: TaskKind): String = read("base") + "\n\n" + read(when(task) {
        TaskKind.KNOWLEDGE -> "knowledge"; TaskKind.REVIEW -> "review"; TaskKind.ORGANIZE -> "organize"; TaskKind.HINT -> "hint"; TaskKind.EXPLAIN -> "explain"; TaskKind.ANALYZE -> "analyze"
        TaskKind.SEARCH -> "search"; TaskKind.SUMMARY -> "summary"; TaskKind.VARIANT -> "variant"; TaskKind.CHECK -> "check"; TaskKind.MEMORY -> "memory"
    })
}
