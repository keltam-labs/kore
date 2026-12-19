package com.keltam.kore.compiler.resolver

internal enum class DesignTokenKind { Name, Number, Literal, Punctuation }

internal data class DesignToken(
    val text: String,
    val line: Int,
    val kind: DesignTokenKind,
)

internal fun lexDesignSource(source: String): List<DesignToken> = DesignLexer(source).lex()

private class DesignLexer(
    private val source: String,
) {
    private val tokens = mutableListOf<DesignToken>()
    private var offset = 0
    private var line = 1

    fun lex(): List<DesignToken> {
        code()
        return tokens
    }

    private fun code(template: Boolean = false) {
        var braces = 0
        while (offset < source.length) {
            val char = peek()
            when {
                char == '}' && template && braces == 0 -> {
                    emit("}", DesignTokenKind.Punctuation)
                    advance()
                    return
                }
                char.isWhitespace() -> advance()
                at("//") -> while (offset < source.length && peek() !in "\r\n") advance()
                at("/*") -> blockComment()
                char == '"' -> string()
                char == '\'' -> character()
                char == '`' -> {
                    advance()
                    scan(DesignTokenKind.Name) { it != '`' && it !in "\r\n" }
                    if (peek() == '`') {
                        advance()
                    }
                }
                char.isLetter() || char == '_' -> scan(DesignTokenKind.Name) { it.isLetterOrDigit() || it == '_' }
                char.isDigit() || (char == '.' && peek(1).isDigit()) -> number()
                else -> {
                    if (char == '{') {
                        braces++
                    }
                    if (char == '}') {
                        braces--
                    }
                    val operator = operators.firstOrNull(::at) ?: char.toString()
                    emit(operator, DesignTokenKind.Punctuation)
                    advance(operator.length)
                }
            }
        }
    }

    private fun blockComment() {
        advance(2)
        var depth = 1
        while (offset < source.length && depth > 0) {
            when {
                at("/*") -> {
                    depth++
                    advance(2)
                }
                at("*/") -> {
                    depth--
                    advance(2)
                }
                else -> advance()
            }
        }
    }

    private fun string() {
        val delimiter = if (at("\"\"\"")) "\"\"\"" else "\""
        emit(delimiter, DesignTokenKind.Literal)
        advance(delimiter.length)
        while (offset < source.length && !at(delimiter)) {
            when {
                delimiter.length == 1 && peek() == '\\' -> advance(2)
                at("\${") -> {
                    emit("{", DesignTokenKind.Punctuation)
                    advance(2)
                    code(template = true)
                }
                else -> advance()
            }
        }
        if (at(delimiter)) {
            advance(delimiter.length)
        }
    }

    private fun character() {
        emit("'", DesignTokenKind.Literal)
        advance()
        while (offset < source.length && peek() !in "'\r\n") {
            advance(if (peek() == '\\') 2 else 1)
        }
        if (peek() == '\'') {
            advance()
        }
    }

    private fun number() {
        val start = offset
        val radix = when {
            at("0x", true) -> 16
            at("0b", true) -> 2
            else -> 10
        }
        if (radix != 10) {
            advance(2)
        }
        digits(radix)
        if (radix == 10 && peek() == '.' && peek(1).isDigit()) {
            advance()
            digits(radix)
        }
        if (radix == 10 && peek() in "eE") {
            advance()
            if (peek() in "+-") {
                advance()
            }
            digits(radix)
        }
        if (peek() in "uU") {
            advance()
        }
        if (peek() in "lL" || (radix == 10 && peek() in "fF")) {
            advance()
        }
        emit(source.substring(start, offset), DesignTokenKind.Number)
    }

    private fun digits(radix: Int) {
        while (peek().digitToIntOrNull(radix) != null || peek() == '_') advance()
    }

    private fun scan(
        kind: DesignTokenKind,
        accepts: (Char) -> Boolean,
    ) {
        val start = offset
        while (offset < source.length && accepts(peek())) advance()
        emit(source.substring(start, offset), kind)
    }

    private fun at(
        text: String,
        ignoreCase: Boolean = false,
    ) = source.startsWith(text, offset, ignoreCase)

    private fun peek(ahead: Int = 0) = source.getOrElse(offset + ahead) { '\u0000' }

    private fun advance(count: Int = 1) {
        repeat(minOf(count, source.length - offset)) {
            if (peek() == '\n' || (peek() == '\r' && peek(1) != '\n')) {
                line++
            }
            offset++
        }
    }

    private fun emit(
        text: String,
        kind: DesignTokenKind,
    ) {
        tokens += DesignToken(text, line, kind)
    }
}

private val operators = listOf("?.", "::", "->", "==", "!=", ">=", "<=", "..", "?:")
