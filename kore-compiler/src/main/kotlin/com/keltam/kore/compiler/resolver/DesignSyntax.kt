package com.keltam.kore.compiler.resolver

/** Índices de delimitadores y ámbitos para recorrer expresiones sin construir un AST de Kotlin. */
internal class DesignSyntax(
    source: String,
) {
    private val tokens = lexDesignSource(source)
    val indices = tokens.indices
    private val pairs = IntArray(tokens.size) { -1 }
    private val parents = IntArray(tokens.size) { -1 }

    init {
        val stack = ArrayDeque<Int>()
        for (index in indices) {
            parents[index] = stack.lastOrNull() ?: -1
            val closing = delimiters[get(index)]
            if (closing != null) {
                stack.addLast(index)
            } else if (get(index) == stack.lastOrNull()?.let { delimiters[get(it)] }) {
                val open = stack.removeLast()
                pairs[open] = index
                pairs[index] = open
            }
        }
    }

    operator fun get(index: Int): String = tokens.getOrNull(index)?.text.orEmpty()

    fun line(index: Int): Int = tokens.getOrNull(index)?.line ?: -1

    fun isName(index: Int) = tokens.getOrNull(index)?.kind == DesignTokenKind.Name

    fun isNumber(index: Int) = tokens.getOrNull(index)?.kind == DesignTokenKind.Number

    fun pair(index: Int): Int = pairs.getOrElse(index) { -1 }

    fun parent(index: Int): Int = parents.getOrElse(index) { -1 }

    fun scopes(index: Int): Sequence<Int> = generateSequence(parent(index).takeIf { it >= 0 }) {
        parent(it).takeIf { parent -> parent >= 0 }
    }

    fun direct(range: IntRange): Sequence<Int> = sequence {
        var index = range.first
        while (index <= range.last) {
            yield(index)
            index = maxOf(index, pair(index)) + 1
        }
    }

    fun arguments(open: Int): List<DesignArgument> {
        val close = pair(open)
        if (close <= open) {
            return emptyList()
        }
        val starts = listOf(open) + direct(open + 1 until close).filter { get(it) == "," }
        return starts.zip(starts.drop(1) + close).mapNotNull { (before, end) ->
            val start = before + 1
            if (start >= end) {
                null
            } else if (isName(start) && get(start + 1) == "=") {
                DesignArgument(get(start), start, start + 2 until end)
            } else {
                DesignArgument(null, start, start until end)
            }
        }
    }

    fun unwrap(range: IntRange): IntRange {
        var expression = range
        while (get(expression.first) == "(" && pair(expression.first) == expression.last) {
            expression = expression.first + 1 until expression.last
        }
        return expression
    }

    fun path(range: IntRange): List<String>? {
        val expression = unwrap(range)
        val end = expression.last
        if (expression.isEmpty() || !isName(end)) {
            return null
        }
        if (expression.first == end) {
            return listOf(get(end))
        }
        if (!isDot(end - 1)) {
            return null
        }
        return path(expression.first..end - 2)?.plus(get(end))
    }

    fun isCall(index: Int) = get(index + 1) == "(" && line(index) == line(index + 1)

    fun isDot(index: Int) = get(index) in setOf(".", "?.")

    fun receiver(selector: Int): IntRange? {
        if (!isDot(selector - 1)) {
            return null
        }
        val end = selector - 2
        return expressionStart(end)..end
    }

    private fun expressionStart(end: Int): Int {
        val open = pair(end)
        val start = if (get(end) == ")" && open >= 0) {
            if (isName(open - 1) && isCall(open - 1) && get(open - 1) !in controlKeywords) open - 1 else open
        } else {
            end
        }
        return if (isDot(start - 1)) expressionStart(start - 2) else start
    }

    fun pathEnd(start: Int): Int {
        var end = start
        while (isDot(end + 1) && isName(end + 2)) end += 2
        return end
    }
}

internal data class DesignArgument(
    val name: String?,
    val start: Int,
    val expression: IntRange,
)

private val delimiters = mapOf("(" to ")", "[" to "]", "{" to "}")
private val controlKeywords = setOf("return", "throw", "if", "else", "when", "while", "for", "in")
