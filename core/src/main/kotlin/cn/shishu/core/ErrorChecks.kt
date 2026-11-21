package cn.shishu.core

import java.math.BigDecimal

internal object ErrorChecks {
    private val number = Regex("[+-]?(?:[0-9]{1,12}(?:\\.[0-9]{1,8})?)")
    private val term = Regex("([+-]?)([0-9]{1,12}(?:\\.[0-9]{1,8})?)?(?:\\*?([a-z])(?:\\^([1-6]))?)?")
    private val speculation = Regex("粗心|马虎|不认真|不细心|性格|掌握率|正确答案|标准答案|正确(?:的解|解为|结果)|答案(?:是|为|应为)|我不会|不知道怎么")
    private val observation = Regex("为零|为负|为正|非零|不为零|分母|定义域|值域|端点|等号条件|负数|正数|异号|同号|单调|可导|连续|重根|垂直|平行|斜率|逆命题|充分|必要|负根|正根|导数|系数|绝对值|增根|(?:得到|等于|大于|小于|至少|至多)\\s*[+-]?[0-9]")
    private val scalarNotation = Regex("[A-Za-z0-9\\s\\-−+*/^()\\[\\]{}.=＝<>≤≥≠!²³×÷$]+")
    private val mismatch = Regex("不等|不符|矛盾|不相容|不满足|不成立|漏|不在|未检|反例|不能|无定义|相反|并非|不可能|不保证")
    private val algebraCheck = Regex("代入|代回|移项|符号|正负号|负号|两边|两侧|左边|右边|系数|常数项|相消|展开|合并同类项")
    private val alternative = Regex("反例|不满足.{0,12}的|不成立的|不是.{0,8}的解|或|假设")
    private val trial = Regex("试取|试代|试算|候选|假设|反设|反证|尝试|检验是否|验证是否|若取")
    private val discarded = Regex("舍去|排除|假设不成立|不能取|不满足|不是解|不合题意")
    private val equationPrefix = Regex("^(?:解(?:下列)?方程|求解方程|已知方程|方程)\\s*[:：]?\\s*")
    private val mathSpace = Regex("\\s*([=+*^＝<>≤≥≠−-])\\s*")
    private val comparison = Regex("!=|<=|>=|[=<>≤≥≠]")

    fun isTrial(line: String, prior: String?, following: String?) = trial.containsMatchIn(line) || prior?.let(trial::containsMatchIn) == true ||
        following?.let(discarded::containsMatchIn) == true

    private data class Sum(val variable: String, val coefficients: Map<Int, BigDecimal>) {
        fun at(value: BigDecimal) = coefficients.entries.fold(BigDecimal.ZERO) { total, (power, coefficient) -> total + coefficient * value.pow(power) }
    }

    private fun sum(text: String): Sum? {
        if (text.length !in 1..128) return null
        val parts = mutableMapOf<Int, BigDecimal>()
        var variable = ""; var offset = 0
        while (offset < text.length) {
            val match = term.matchAt(text, offset) ?: return null
            val (sign, magnitude, symbol, exponent) = match.destructured
            if (magnitude.isEmpty() && (symbol.isEmpty() || '*' in match.value) || offset > 0 && sign.isEmpty()) return null
            if (symbol.isNotEmpty()) {
                if (variable.isNotEmpty() && variable != symbol) return null
                variable = symbol
            }
            val power = if (symbol.isEmpty()) 0 else exponent.toIntOrNull() ?: 1
            val coefficient = magnitude.toBigDecimalOrNull() ?: BigDecimal.ONE
            parts[power] = parts.getOrDefault(power, BigDecimal.ZERO) + if (sign == "-") -coefficient else coefficient
            offset += match.value.length
        }
        return Sum(variable, parts.filterValues { it.signum() != 0 })
    }

    private data class Equation(val left: Sum, val right: Sum, val variable: String, val assignment: BigDecimal?, val operator: String) {
        val degrees = (left.coefficients.keys + right.coefficients.keys)
        fun delta(power: Int) = left.coefficients.getOrDefault(power, BigDecimal.ZERO) - right.coefficients.getOrDefault(power, BigDecimal.ZERO)
        fun holds(value: BigDecimal): Boolean {
            val order = left.at(value).compareTo(right.at(value))
            return when (operator) { "=" -> order == 0; "!=", "≠" -> order != 0; "<" -> order < 0; ">" -> order > 0; "<=", "≤" -> order <= 0; else -> order >= 0 }
        }
    }

    private fun equation(text: String): Equation? {
        if (text.length > 300) return null
        val plain = text.trim().replaceFirst(equationPrefix, "").removeSuffix("。").trim().removeSurrounding("$").removeSurrounding("\\(", "\\)").trim().replace(mathSpace, "$1")
            .replace('−', '-').replace('＝', '=').replace("²", "^2").replace("³", "^3")
        val match = comparison.findAll(plain).singleOrNull() ?: return null
        val sides = listOf(plain.substring(0, match.range.first), plain.substring(match.range.last + 1))
        val left = sum(sides.first()) ?: return null; val right = sum(sides.last()) ?: return null
        val variables = listOf(left.variable, right.variable).filter(String::isNotEmpty).distinct()
        if (variables.size > 1) return null
        val variable = variables.singleOrNull().orEmpty()
        val assignment = when {
            sides.first() == variable && number.matches(sides.last()) -> sides.last().toBigDecimal()
            sides.last() == variable && number.matches(sides.first()) -> sides.first().toBigDecimal()
            else -> null
        }
        return Equation(left, right, variable, assignment.takeIf { match.value == "=" }, match.value)
    }

    fun explanation(candidate: ErrorCandidate, line: String, condition: String, body: String): String? {
        if (line.trim() == condition.trim() || speculation.containsMatchIn(candidate.explanation + candidate.quote + candidate.knowledge)) return null
        val premise = equation(condition); val step = equation(line)
        if (step != null && candidate.quote.trim() != line.trim()) return null
        if (condition != body.trim() && alternative.containsMatchIn(body)) return null
        if (step?.assignment != null && condition != body.trim()) {
            val original = equation(body)
            if (original?.variable == step.variable && original.holds(step.assignment)) return null
        }
        if (premise != null && step != null) {
            if (!algebraCheck.containsMatchIn(candidate.explanation)) return null
            if (step.variable.isEmpty()) return if (step.holds(BigDecimal.ZERO)) null else
                "核对这一行：左边为 ${step.left.at(BigDecimal.ZERO).short()}，右边为 ${step.right.at(BigDecimal.ZERO).short()}，两数不满足「${step.operator}」。"
            if (premise.variable != step.variable) return null
            step.assignment?.let { value ->
                val left = premise.left.at(value); val right = premise.right.at(value)
                return if (premise.holds(value)) null else "把「${line.trim()}」代回「$condition」：左边为 ${left.short()}，右边为 ${right.short()}，" +
                    if (premise.operator == "=") "两边不等。" else "不满足「${premise.operator}」。"
            }
            if (premise.operator == "=" && step.operator == "=" && (premise.degrees + step.degrees).all { it <= 1 } && premise.delta(1).signum() != 0 && step.delta(1).signum() != 0 &&
                (premise.delta(0) * step.delta(1)).compareTo(step.delta(0) * premise.delta(1)) != 0)
                return "把「$condition」和这一行的未知项都移至左边，配成相同系数；常数项不同，两个等式不能同时成立。"
            return null
        }
        if (comparison.containsMatchIn(line) && comparison.containsMatchIn(condition) &&
            (step?.assignment != null || scalarNotation.matches(line) && scalarNotation.matches(condition)) ||
            candidate.quote !in candidate.explanation || condition !in candidate.explanation) return null
        val reasoning = candidate.explanation.replace(candidate.quote, "").replace(condition, "")
        return candidate.explanation.takeIf { reasoning.length >= 8 && observation.containsMatchIn(reasoning) && mismatch.containsMatchIn(reasoning) }
    }

    private fun BigDecimal.short() = stripTrailingZeros().toPlainString()
}
