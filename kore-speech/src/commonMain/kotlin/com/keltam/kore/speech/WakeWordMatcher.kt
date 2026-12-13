package com.keltam.kore.speech

/** Busca la frase de activación en una transcripción y conserva el texto original de la orden. */
public class WakeWordMatcher(wakeWord: WakeWord) {
    private val greetings = (wakeWord.greetings + wakeWord.greeting).map(::normalize).filter(String::isNotEmpty).toSet()
    private val names = (wakeWord.nameVariants + wakeWord.name).map(::normalize).filter(String::isNotEmpty).toSet()
    private val name = normalize(wakeWord.name)
    private val wholePhrases = wakeWord.wholePhrases.map { phrase ->
        words.findAll(phrase).joinToString(" ") { normalize(it.value) }
    }.toSet()

    /** Encuentra el saludo seguido del nombre, o una de las frases que valen por sí solas. */
    public fun find(text: String): WakeWordMatch? {
        val tokens = words.findAll(text).toList()
        if (tokens.isEmpty()) return null
        val normalized = tokens.map { normalize(it.value) }
        for ((index, token) in normalized.withIndex()) {
            val end = when {
                token in greetings && normalized.getOrNull(index + 1)?.let(::isName) == true -> index + 1
                greetings.any { token.startsWith(it) && isName(token.removePrefix(it)) } -> index
                else -> continue
            }
            val command = text.substring(tokens[end].range.last + 1).trim { !it.isLetterOrDigit() }
            return WakeWordMatch(command.ifEmpty { null })
        }
        return if (normalized.joinToString(" ") in wholePhrases) WakeWordMatch() else null
    }

    private fun isName(word: String): Boolean =
        word in names || (minOf(word.length, name.length) >= 3 && withinOneEdit(word, name))

    private fun withinOneEdit(first: String, second: String): Boolean {
        if (first.length > second.length) return withinOneEdit(second, first)
        if (second.length - first.length > 1) return false
        val mismatch = first.indices.firstOrNull { first[it] != second[it] } ?: return true
        val next = if (first.length == second.length) mismatch + 1 else mismatch
        return first.substring(next) == second.substring(mismatch + 1)
    }

    private companion object {
        val words = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}\\p{M}]*")
        val accents = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')

        fun normalize(value: String): String = buildString {
            for (char in value.lowercase()) {
                if (char.isLetterOrDigit()) append(accents[char] ?: char)
            }
        }
    }
}
