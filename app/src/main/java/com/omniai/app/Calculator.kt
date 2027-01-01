package com.omniai.app

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

internal object Calculator {
    private val request = Regex(
        "^(?:(?:peux-tu |pourrais-tu )?(?:calculer?|combien (?:font|fait)|quel est le r[ée]sultat de)\\s*:?\\s*)(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val plain = Regex("[0-9 .,+×*÷/−()^%\\-]+")
    private val tokens = Regex("\\d+(?:[.,]\\d+)?|[+*/^%()-]")

    fun answer(message: String): String? {
        val input = message.trim().trimEnd('?', '=').trim()
        val explicit = request.matchEntire(input)
        val rawExpression = (explicit?.groupValues?.get(1) ?: input).replace('×', '*').replace('÷', '/').replace('−', '-')
            .replace(Regex("\\b(?:multipli[ée] par|fois)\\b", RegexOption.IGNORE_CASE), "*")
            .replace(Regex("\\bdivis[ée] par\\b", RegexOption.IGNORE_CASE), "/")
            .replace(Regex("\\bplus\\b", RegexOption.IGNORE_CASE), "+")
            .replace(Regex("\\bmoins\\b", RegexOption.IGNORE_CASE), "-")
            .replace(Regex("\\b(pour cent|%)\\s*(?:de|du)\\s+", RegexOption.IGNORE_CASE), "% * ")
            .replace(Regex("%\\s+(?:de|du)\\s+", RegexOption.IGNORE_CASE), "% * ")
        val expression = if (plain.matches(rawExpression)) rawExpression
            else FrenchNumbers.convertExpression(rawExpression) ?: return null
        if (!plain.matches(expression) || (explicit == null && expression.none { it in "+*/^%()-" })) return null
        if (expression.length > 180) return "Le calcul est trop long."
        val parts = tokens.findAll(expression).map { it.value }.toList()
        if (parts.joinToString("") != expression.replace(" ", "")) return "Vérifie les nombres et les opérateurs."
        return try {
            val parser = Parser(parts)
            val result = parser.sum()
            require(parser.finished)
            val output = result.stripTrailingZeros().toPlainString().replace('.', ',')
            if (output.length > 180) "Le résultat dépasse la taille prise en charge."
            else if (parser.approximate) "≈ $output" else output
        } catch (_: ArithmeticException) {
            "Ce calcul est indéfini ou dépasse la précision prise en charge."
        } catch (_: IllegalArgumentException) {
            "Vérifie les nombres, les opérateurs et les parenthèses."
        }
    }

    private class Parser(private val parts: List<String>) {
        private var index = 0
        var approximate = false
            private set
        val finished get() = index == parts.size

        fun sum(): BigDecimal {
            var value = product()
            while (true) value = when {
                take("+") -> value.add(product())
                take("-") -> value.subtract(product())
                else -> return value
            }
        }

        private fun product(): BigDecimal {
            var value = unary()
            while (true) value = when {
                take("*") -> value.multiply(unary())
                take("/") -> divide(value, unary())
                else -> return value
            }
        }

        private fun divide(left: BigDecimal, right: BigDecimal): BigDecimal {
            if (right.signum() == 0) throw ArithmeticException()
            return try { left.divide(right) } catch (_: ArithmeticException) {
                approximate = true
                left.divide(right, MathContext(24, RoundingMode.HALF_EVEN))
            }
        }

        private fun unary(): BigDecimal = when {
            take("+") -> unary()
            take("-") -> unary().negate()
            else -> power()
        }

        private fun power(): BigDecimal {
            var value = if (take("(")) sum().also { require(take(")")) }
                else parts.getOrNull(index++)?.replace(',', '.')?.toBigDecimalOrNull() ?: throw IllegalArgumentException()
            if (take("%")) value = value.movePointLeft(2)
            if (take("^")) {
                val exponent = unary().intValueExact()
                if (exponent !in -30..30 || value.precision() > 180 || value.scale() !in -180..180) throw ArithmeticException()
                value = if (exponent >= 0) value.pow(exponent) else divide(BigDecimal.ONE, value.pow(-exponent))
            }
            if (value.precision() > 1024 || value.scale() !in -1024..1024) throw ArithmeticException()
            return value
        }

        private fun take(token: String): Boolean {
            if (parts.getOrNull(index) != token) return false
            index++
            return true
        }
    }
}
