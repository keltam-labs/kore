package com.keltam.kore.compiler.resolver

/** Índices de delimitadores y ámbitos para recorrer expresiones sin construir un AST de Kotlin. */
internal class DesignSyntax(
    source: String,
) {
    private val tokens = lexDesignSource(source = source)
    val indices = tokens.indices
    private val pairs = IntArray(size = tokens.size) { -1 }
    private val parents = IntArray(size = tokens.size) { -1 }

    init {
        val stack = ArrayDeque<Int>()
        for (index in indices) {
            parents[index] = stack.lastOrNull() ?: -1
            val closing = delimiters[get(index = index)]
            if (closing != null) {
                stack.addLast(element = index)
            } else if (get(index = index) == stack.lastOrNull()?.let { delimiters[get(index = it)] }) {
                val open = stack.removeLast()
                pairs[open] = index
                pairs[index] = open
            }
        }
    }

    operator fun get(index: Int): String = tokens.getOrNull(index = index)?.text.orEmpty()

    fun line(index: Int): Int = tokens.getOrNull(index = index)?.line ?: -1

    fun isName(index: Int) = tokens.getOrNull(index = index)?.kind == DesignTokenKind.Name

    fun isNumber(index: Int) = tokens.getOrNull(index = index)?.kind == DesignTokenKind.Number

    fun pair(index: Int): Int = pairs.getOrElse(index = index) { -1 }

    fun parent(index: Int): Int = parents.getOrElse(index = index) { -1 }

    fun scopes(index: Int): Sequence<Int> = generateSequence(seed = parent(index = index).takeIf { it >= 0 }) {
        parent(index = it).takeIf { parent -> parent >= 0 }
    }

    fun direct(range: IntRange): Sequence<Int> = sequence {
        var index = range.first
        while (index <= range.last) {
            yield(value = index)
            index = maxOf(
                a = index,
                b = pair(index = index),
            ) + 1
        }
    }

    fun arguments(open: Int): List<DesignArgument> {
        val close = pair(index = open)
        if (close <= open) {
            return emptyList()
        }
        val starts = listOf(element = open) + direct(range = open + 1 until close).filter { get(index = it) == "," }
        return starts.zip(other = starts.drop(n = 1) + close).mapNotNull { (before, end) ->
            val start = before + 1
            if (start >= end) {
                null
            } else if (isName(index = start) && get(index = start + 1) == "=") {
                DesignArgument(
                    name = get(index = start),
                    start = start,
                    expression = start + 2 until end,
                )
            } else {
                DesignArgument(
                    name = null,
                    start = start,
                    expression = start until end,
                )
            }
        }
    }

    fun unwrap(range: IntRange): IntRange {
        var expression = range
        while (get(index = expression.first) == "(" && pair(index = expression.first) == expression.last) {
            expression = expression.first + 1 until expression.last
        }
        return expression
    }

    fun path(range: IntRange): List<String>? {
        val expression = unwrap(range = range)
        val end = expression.last
        if (expression.isEmpty() || !isName(index = end)) {
            return null
        }
        if (expression.first == end) {
            return listOf(element = get(index = end))
        }
        if (!isDot(index = end - 1)) {
            return null
        }
        return path(range = expression.first..end - 2)?.plus(element = get(index = end))
    }

    fun isCall(index: Int) = get(index = index + 1) == "(" && line(index = index) == line(index = index + 1)

    fun isDot(index: Int) = get(index = index) in setOf(".", "?.")

    fun receiver(selector: Int): IntRange? {
        if (!isDot(index = selector - 1)) {
            return null
        }
        val end = selector - 2
        return expressionStart(end = end)..end
    }

    private fun expressionStart(end: Int): Int {
        val open = pair(index = end)
        val start = if (get(index = end) == ")" && open >= 0) {
            if (isName(index = open - 1) && isCall(index = open - 1) &&
                get(index = open - 1) !in controlKeywords
            ) {
                open - 1
            } else {
                open
            }
        } else {
            end
        }
        return if (isDot(index = start - 1)) expressionStart(end = start - 2) else start
    }

    fun pathEnd(start: Int): Int {
        var end = start
        while (isDot(index = end + 1) && isName(index = end + 2)) end += 2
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
