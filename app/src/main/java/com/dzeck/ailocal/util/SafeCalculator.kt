package com.dzeck.ailocal.util

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import java.math.BigDecimal
import java.math.MathContext

class CalculationException(message: String) : Exception(message)

/**
 * Safe arithmetic expression evaluator. Implements a classic recursive-descent
 * parser over a token stream: no eval(), no scripting engine, no reflection.
 *
 * Supported grammar:
 *   expression := term (('+' | '-') term)*
 *   term       := factor (('*' | '/' | '%') factor)*
 *   factor     := unary ('^' factor)?            (right associative)
 *   unary      := ('-' | '+') unary | primary
 *   primary    := number | constant | function '(' args ')' | '(' expression ')'
 *
 * Functions: sqrt, sin, cos, tan, log (base 10), ln, abs, round, floor, ceil.
 * Constants: pi, e. Trigonometry uses radians.
 */
class SafeCalculator {

    fun evaluate(expression: String): Double {
        val cleaned = expression.trim()
        if (cleaned.isEmpty()) throw CalculationException("Ekspresi kosong")
        if (cleaned.length > MAX_EXPRESSION_LENGTH) {
            throw CalculationException("Ekspresi terlalu panjang (maks $MAX_EXPRESSION_LENGTH karakter)")
        }
        val tokens = tokenize(cleaned)
        if (tokens.size > MAX_TOKENS) {
            throw CalculationException("Ekspresi terlalu kompleks (maks $MAX_TOKENS token)")
        }
        val parser = Parser(tokens)
        val value = parser.parseExpression()
        parser.expectEnd()
        if (value.isNaN() || value.isInfinite()) {
            throw CalculationException("Hasil tidak valid (pembagian nol atau di luar rentang)")
        }
        return value
    }

    /** Formats a result for display: integers without decimals, else 10 significant digits. */
    fun formatResult(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "tidak valid"
        if (value == value.toLong().toDouble() && abs(value) < 1e15) {
            return value.toLong().toString()
        }
        return BigDecimal(value).round(MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private sealed class Token {
        data class Number(val value: Double) : Token()
        data class Identifier(val name: String) : Token()
        data class Operator(val symbol: Char) : Token()
        data object LeftParen : Token()
        data object RightParen : Token()
        data object Comma : Token()
    }

    private fun tokenize(input: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var index = 0
        while (index < input.length) {
            val char = input[index]
            when {
                char.isWhitespace() -> index++
                char.isDigit() || char == '.' -> {
                    var end = index
                    var dotCount = 0
                    while (end < input.length && (input[end].isDigit() || input[end] == '.')) {
                        if (input[end] == '.') dotCount++
                        end++
                    }
                    if (dotCount > 1) {
                        throw CalculationException("Angka tidak valid dekat posisi ${index + 1}")
                    }
                    val text = input.substring(index, end)
                    val value = text.toDoubleOrNull()
                        ?: throw CalculationException("Angka tidak valid: $text")
                    tokens += Token.Number(value)
                    index = end
                }
                char.isLetter() -> {
                    var end = index
                    while (end < input.length && (input[end].isLetter() || input[end].isDigit())) end++
                    tokens += Token.Identifier(input.substring(index, end))
                    index = end
                }
                char in "+-*/%^" -> {
                    tokens += Token.Operator(char)
                    index++
                }
                char == '(' -> {
                    tokens += Token.LeftParen
                    index++
                }
                char == ')' -> {
                    tokens += Token.RightParen
                    index++
                }
                char == ',' -> {
                    tokens += Token.Comma
                    index++
                }
                else -> throw CalculationException("Karakter tidak dikenal: '$char'")
            }
        }
        return tokens
    }

    private class Parser(private val tokens: List<Token>) {
        private var position = 0

        fun parseExpression(): Double {
            var left = parseTerm()
            while (true) {
                val operator = peekOperator() ?: return left
                if (operator != '+' && operator != '-') return left
                position++
                val right = parseTerm()
                left = if (operator == '+') left + right else left - right
            }
        }

        private fun parseTerm(): Double {
            var left = parseFactor()
            while (true) {
                val operator = peekOperator() ?: return left
                if (operator != '*' && operator != '/' && operator != '%') return left
                position++
                val right = parseFactor()
                left = when (operator) {
                    '*' -> left * right
                    '/' -> left / right
                    else -> left % right
                }
            }
        }

        private fun parseFactor(): Double {
            val base = parseUnary()
            val operator = peekOperator()
            if (operator == '^') {
                position++
                val exponent = parseFactor() // right associative
                return base.pow(exponent)
            }
            return base
        }

        private fun parseUnary(): Double {
            val operator = peekOperator()
            if (operator == '-') {
                position++
                return -parseUnary()
            }
            if (operator == '+') {
                position++
                return parseUnary()
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Double {
            val token = peek() ?: throw CalculationException("Ekspresi berakhir tidak terduga")
            when (token) {
                is Token.Number -> {
                    position++
                    return token.value
                }
                is Token.Identifier -> {
                    position++
                    val name = token.name.lowercase()
                    if (peek() == Token.LeftParen) {
                        position++ // consume '('
                        val arguments = mutableListOf<Double>()
                        if (peek() != Token.RightParen) {
                            arguments += parseExpression()
                            while (peek() == Token.Comma) {
                                position++
                                arguments += parseExpression()
                            }
                        }
                        expectRightParen()
                        return applyFunction(name, arguments)
                    }
                    return when (name) {
                        "pi" -> Math.PI
                        "e" -> Math.E
                        else -> throw CalculationException("Konstanta tidak dikenal: $name")
                    }
                }
                Token.LeftParen -> {
                    position++
                    val value = parseExpression()
                    expectRightParen()
                    return value
                }
                else -> throw CalculationException("Token tidak terduga dalam ekspresi")
            }
        }

        private fun applyFunction(name: String, args: List<Double>): Double {
            fun single(): Double {
                if (args.size != 1) {
                    throw CalculationException("Fungsi $name membutuhkan tepat satu argumen")
                }
                return args[0]
            }
            return when (name) {
                "sqrt" -> single().also { if (it < 0) throw CalculationException("sqrt dari bilangan negatif") }.let { sqrt(it) }
                "sin" -> sin(single())
                "cos" -> cos(single())
                "tan" -> tan(single())
                "log" -> single().also { if (it <= 0) throw CalculationException("log membutuhkan nilai positif") }.let { log10(it) }
                "ln" -> single().also { if (it <= 0) throw CalculationException("ln membutuhkan nilai positif") }.let { ln(it) }
                "abs" -> abs(single())
                "round" -> roundToLong(single()).toDouble()
                "floor" -> floor(single())
                "ceil" -> ceil(single())
                else -> throw CalculationException("Fungsi tidak dikenal: $name")
            }
        }

        private fun roundToLong(value: Double): Long = Math.round(value)

        private fun peek(): Token? = tokens.getOrNull(position)

        private fun peekOperator(): Char? {
            val token = peek()
            return (token as? Token.Operator)?.symbol
        }

        private fun expectRightParen() {
            if (peek() != Token.RightParen) {
                throw CalculationException("Kurung tutup hilang")
            }
            position++
        }

        fun expectEnd() {
            if (position < tokens.size) {
                throw CalculationException("Ada sisa token yang tidak dapat diproses")
            }
        }
    }

    companion object {
        const val MAX_EXPRESSION_LENGTH = 200
        const val MAX_TOKENS = 128
    }
}
