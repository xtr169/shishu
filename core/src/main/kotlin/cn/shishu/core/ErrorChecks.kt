package cn.shishu.core

import java.math.BigDecimal

internal object ErrorChecks {
    private val number = Regex("[+-]?(?:[0-9]{1,12}(?:\\.[0-9]{1,8})?)")
    private val term = Regex("([+-]?)([0-9]{1,12}(?:\\.[0-9]{1,8})?)?(?:\\*?([a-z])(?:\\^([1-6]))?)?")
    private val speculation = Regex("粗心|马虎|不认真|不细心|性格|掌握率|正确答案|标准答案|我不会|不知道怎么")
    private val checkWords = Regex("代入|代回|两边|不等|异号|同号|为零|为负|不为零|漏掉|遗漏|分母|定义域|不满足|不成立|矛盾|不相容|反例|端点|负数|正数|范围")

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

    private data class Equation(val left: Sum, val right: Sum, val variable: String, val assignment: BigDecimal?) {
        val degrees = (left.coefficients.keys + right.coefficients.keys)
        fun delta(power: Int) = left.coefficients.getOrDefault(power, BigDecimal.ZERO) - right.coefficients.getOrDefault(power, BigDecimal.ZERO)
    }

    private fun equation(text: String): Equation? {
        val plain = text.trim().removePrefix("解方程：").removeSurrounding("$").trim().replace(Regex("\\s*([=+*^＝−-])\\s*"), "$1")
            .replace('−', '-').replace('＝', '=').replace("²", "^2").replace("³", "^3")
        val sides = plain.split('='); if (sides.size != 2) return null
        val left = sum(sides.first()) ?: return null; val right = sum(sides.last()) ?: return null
        val variables = listOf(left.variable, right.variable).filter(String::isNotEmpty).distinct()
        if (variables.size > 1) return null
        val variable = variables.singleOrNull().orEmpty()
        val assignment = when {
            sides.first() == variable && number.matches(sides.last()) -> sides.last().toBigDecimal()
            sides.last() == variable && number.matches(sides.first()) -> sides.first().toBigDecimal()
            else -> null
        }
        return Equation(left, right, variable, assignment)
    }

    fun explanation(candidate: ErrorCandidate, line: String, condition: String, body: String): String? {
        if (line.trim() == condition.trim() || speculation.containsMatchIn(candidate.explanation + candidate.quote + candidate.knowledge)) return null
        val premise = equation(condition); val step = equation(line)
        if (step != null && candidate.quote.trim() != line.trim()) return null
        if (step?.assignment != null && condition != body.trim()) {
            val original = equation(body)
            if (original?.variable == step.variable && original.left.at(step.assignment).compareTo(original.right.at(step.assignment)) == 0) return null
        }
        if (premise != null && step != null) {
            if (step.variable.isEmpty()) return if (step.delta(0).signum() != 0) "核对这一行：等号两侧分别为 ${step.left.at(BigDecimal.ZERO).short()} 和 ${step.right.at(BigDecimal.ZERO).short()}，两数不相等。" else null
            if (premise.variable != step.variable) return null
            step.assignment?.let { value ->
                val left = premise.left.at(value); val right = premise.right.at(value)
                return if (left.compareTo(right) == 0) null else "把「${line.trim()}」代回「$condition」：左边为 ${left.short()}，右边为 ${right.short()}，两边不等。"
            }
            if ((premise.degrees + step.degrees).all { it <= 1 } && premise.delta(1).signum() != 0 && step.delta(1).signum() != 0 &&
                (premise.delta(0) * step.delta(1)).compareTo(step.delta(0) * premise.delta(1)) != 0)
                return "把「$condition」和这一行的未知项都移至左边，配成相同系数；常数项不同，两个等式不能同时成立。"
            return null
        }
        if (candidate.conditionQuote.isBlank() || candidate.quote !in candidate.explanation || condition !in candidate.explanation) return null
        val reasoning = candidate.explanation.replace(candidate.quote, "").replace(condition, "")
        return candidate.explanation.takeIf { reasoning.length >= 8 && checkWords.containsMatchIn(reasoning) }
    }

    private fun BigDecimal.short() = stripTrailingZeros().toPlainString()
}
