package com.keltam.kore.speech

/** Busca la frase de activación en una transcripción y conserva el texto original de la orden. */
public class WakeWordMatcher(
    wakeWord: WakeWord,
) {
    private val greetings = (wakeWord.greetings + wakeWord.greeting).map(::normalizedWords).filter { it.isNotEmpty() }
    private val names = (wakeWord.nameVariants + wakeWord.name).map(::normalizedWords).filter { it.isNotEmpty() }
    private val name = normalizedWords(wakeWord.name)
    private val wholePhrases = wakeWord.wholePhrases.map(::normalizedWords).toSet()

    /** Encuentra el saludo seguido del nombre, o una de las frases que valen por sí solas. */
    public fun find(text: String): WakeWordMatch? {
        val tokens = words.findAll(text).toList()
        if (tokens.isEmpty()) {
            return null
        }
        val normalized = tokens.map { normalize(it.value) }
        for (index in normalized.indices) {
            val end = greetings
                .mapNotNull { greeting ->
                    val nameStart = index + greeting.size
                    if (normalized.startsAt(index, greeting)) nameEnd(normalized, nameStart) else null
                }.maxOrNull() ?: if (isJoined(normalized[index])) index + 1 else continue
            val command = text.substring(tokens[end - 1].range.last + 1).trim { !it.isLetterOrDigit() }
            return WakeWordMatch(command.ifEmpty { null })
        }
        return if (normalized in wholePhrases) WakeWordMatch() else null
    }

    private fun nameEnd(
        tokens: List<String>,
        start: Int,
    ): Int? {
        val exactEnd = names.filter { tokens.startsAt(start, it) }.maxOfOrNull { start + it.size }
        val end = start + name.size
        val tolerantEnd = end.takeIf {
            end <= tokens.size && isNearName(tokens.subList(start, end))
        }
        return maxOf(exactEnd ?: start, tolerantEnd ?: start).takeIf { it > start }
    }

    private fun isJoined(token: String): Boolean = greetings.any { greeting ->
        greeting.size == 1 && token.startsWith(greeting[0]) && token.removePrefix(greeting[0]).let { suffix ->
            val candidate = listOf(suffix)
            candidate in names || isNearName(candidate)
        }
    }

    private fun isNearName(candidate: List<String>): Boolean {
        if (candidate.size != name.size) {
            return false
        }
        val differences = name.indices.filter { candidate[it] != name[it] }
        if (differences.size > 1) {
            return false
        }
        val index = differences.singleOrNull() ?: return true
        val word = candidate[index]
        val expected = name[index]
        return minOf(word.length, expected.length) >= 3 && withinOneEdit(word, expected)
    }

    private fun List<String>.startsAt(
        start: Int,
        phrase: List<String>,
    ): Boolean = start + phrase.size <= size && phrase.indices.all { this[start + it] == phrase[it] }

    private fun withinOneEdit(
        first: String,
        second: String,
    ): Boolean {
        if (first.length > second.length) {
            return withinOneEdit(second, first)
        }
        if (second.length - first.length > 1) {
            return false
        }
        val mismatch = first.indices.firstOrNull { first[it] != second[it] } ?: return true
        val next = if (first.length == second.length) mismatch + 1 else mismatch
        return first.substring(next) == second.substring(mismatch + 1)
    }

    private companion object {
        val words = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*")
        val accents = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')

        fun normalizedWords(value: String): List<String> = words.findAll(value).map { normalize(it.value) }.toList()

        fun normalize(value: String): String = buildString {
            for (char in value.lowercase()) {
                if (char.isLetterOrDigit()) {
                    append(accents[char] ?: char)
                }
            }
        }
    }
}
