package com.keltam.kore.compiler.resolver

internal enum class DesignTokenKind { Name, Number, Literal, Punctuation }

internal data class DesignToken(
    val text: String,
    val line: Int,
    val kind: DesignTokenKind,
)

internal fun lexDesignSource(source: String): List<DesignToken> = DesignLexer(source = source).lex()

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
                    emit(
                        text = "}",
                        kind = DesignTokenKind.Punctuation,
                    )
                    advance()
                    return
                }
                char.isWhitespace() -> advance()
                at(text = "//") -> while (offset < source.length && peek() !in "\r\n") advance()
                at(text = "/*") -> blockComment()
                char == '"' -> string()
                char == '\'' -> character()
                char == '`' -> {
                    advance()
                    scan(kind = DesignTokenKind.Name) { it != '`' && it !in "\r\n" }
                    if (peek() == '`') {
                        advance()
                    }
                }
                char.isLetter() || char == '_' -> scan(
                    kind = DesignTokenKind.Name,
                ) { it.isLetterOrDigit() || it == '_' }
                char.isDigit() || (char == '.' && peek(ahead = 1).isDigit()) -> number()
                else -> {
                    if (char == '{') {
                        braces++
                    }
                    if (char == '}') {
                        braces--
                    }
                    val operator = operators.firstOrNull(predicate = ::at) ?: char.toString()
                    emit(
                        text = operator,
                        kind = DesignTokenKind.Punctuation,
                    )
                    advance(count = operator.length)
                }
            }
        }
    }

    private fun blockComment() {
        advance(count = 2)
        var depth = 1
        while (offset < source.length && depth > 0) {
            when {
                at(text = "/*") -> {
                    depth++
                    advance(count = 2)
                }
                at(text = "*/") -> {
                    depth--
                    advance(count = 2)
                }
                else -> advance()
            }
        }
    }

    private fun string() {
        val delimiter = if (at(text = "\"\"\"")) "\"\"\"" else "\""
        emit(
            text = delimiter,
            kind = DesignTokenKind.Literal,
        )
        advance(count = delimiter.length)
        while (offset < source.length && !at(text = delimiter)) {
            when {
                delimiter.length == 1 && peek() == '\\' -> advance(count = 2)
                at(text = "\${") -> {
                    emit(
                        text = "{",
                        kind = DesignTokenKind.Punctuation,
                    )
                    advance(count = 2)
                    code(template = true)
                }
                else -> advance()
            }
        }
        if (at(text = delimiter)) {
            advance(count = delimiter.length)
        }
    }

    private fun character() {
        emit(
            text = "'",
            kind = DesignTokenKind.Literal,
        )
        advance()
        while (offset < source.length && peek() !in "'\r\n") {
            advance(count = if (peek() == '\\') 2 else 1)
        }
        if (peek() == '\'') {
            advance()
        }
    }

    private fun number() {
        val start = offset
        val radix = when {
            at(
                text = "0x",
                ignoreCase = true,
            ) -> 16
            at(
                text = "0b",
                ignoreCase = true,
            ) -> 2
            else -> 10
        }
        if (radix != 10) {
            advance(count = 2)
        }
        digits(radix = radix)
        if (radix == 10 && peek() == '.' && peek(ahead = 1).isDigit()) {
            advance()
            digits(radix = radix)
        }
        if (radix == 10 && peek() in "eE") {
            advance()
            if (peek() in "+-") {
                advance()
            }
            digits(radix = radix)
        }
        if (peek() in "uU") {
            advance()
        }
        if (peek() in "lL" || (radix == 10 && peek() in "fF")) {
            advance()
        }
        emit(
            text = source.substring(
                startIndex = start,
                endIndex = offset,
            ),
            kind = DesignTokenKind.Number,
        )
    }

    private fun digits(radix: Int) {
        while (peek().digitToIntOrNull(radix = radix) != null || peek() == '_') advance()
    }

    private fun scan(
        kind: DesignTokenKind,
        accepts: (Char) -> Boolean,
    ) {
        val start = offset
        while (offset < source.length && accepts(peek())) advance()
        emit(
            text = source.substring(
                startIndex = start,
                endIndex = offset,
            ),
            kind = kind,
        )
    }

    private fun at(
        text: String,
        ignoreCase: Boolean = false,
    ) = source.startsWith(
        prefix = text,
        startIndex = offset,
        ignoreCase = ignoreCase,
    )

    private fun peek(ahead: Int = 0) = source.getOrElse(index = offset + ahead) { '\u0000' }

    private fun advance(count: Int = 1) {
        repeat(
            times = minOf(
                a = count,
                b = source.length - offset,
            ),
        ) {
            if (peek() == '\n' || (peek() == '\r' && peek(ahead = 1) != '\n')) {
                line++
            }
            offset++
        }
    }

    private fun emit(
        text: String,
        kind: DesignTokenKind,
    ) {
        tokens += DesignToken(
            text = text,
            line = line,
            kind = kind,
        )
    }
}

private val operators = listOf("?.", "::", "->", "==", "!=", ">=", "<=", "..", "?:")
