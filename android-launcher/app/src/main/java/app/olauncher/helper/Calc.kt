package app.olauncher.helper

/** Tiny calculator for the search box: + - * / % ^ and parentheses. Returns null when the text is not plain math. */
object Calc {
    fun format(query: String): String? {
        val text = query.trim().replace(',', '.').replace('x', '*').replace('×', '*').replace('÷', '/')
        if (text.isEmpty() || !text.any { it.isDigit() }) return null
        if (!text.all { it.isDigit() || it in "+-*/%^(). " }) return null
        // a lone number is not math
        if (text.none { it in "+*/%^()" } && text.drop(1).none { it == '-' }) return null
        val value = try { Parser(text.replace(" ", "")).parse() } catch (_: Exception) { null } ?: return null
        if (value.isNaN() || value.isInfinite()) return null
        return if (value == Math.rint(value) && Math.abs(value) < 1e15) value.toLong().toString()
        else java.math.BigDecimal(value).setScale(8, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parse(): Double? {
            val v = expr()
            return if (i == s.length) v else null
        }

        private fun peek() = if (i < s.length) s[i] else '\u0000'

        private fun expr(): Double {
            var v = term()
            while (peek() == '+' || peek() == '-') {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }

        private fun term(): Double {
            var v = power()
            while (peek() == '*' || peek() == '/' || peek() == '%') {
                val op = s[i++]
                val r = power()
                v = when (op) { '*' -> v * r; '/' -> v / r; else -> v % r }
            }
            return v
        }

        private fun power(): Double {
            val base = unary()
            if (peek() == '^') { i++; return Math.pow(base, power()) }
            return base
        }

        private fun unary(): Double {
            if (peek() == '-') { i++; return -unary() }
            if (peek() == '+') { i++; return unary() }
            if (peek() == '(') {
                i++
                val v = expr()
                if (peek() != ')') throw IllegalArgumentException()
                i++
                return v
            }
            val start = i
            while (peek().isDigit() || peek() == '.') i++
            if (start == i) throw IllegalArgumentException()
            return s.substring(start, i).toDouble()
        }
    }
}
