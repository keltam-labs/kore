package com.keltam.kore.speech

/**
 * App wake phrase. [greetings] and [nameVariants] extend the greeting and name. [wholePhrases] must match the entire
 * transcript. If a later segment adds a command, the recognizer may use [greeting] and [name] in the final text.
 */
public data class WakeWord(
    val greeting: String,
    val name: String,
    val greetings: Set<String> = emptySet(),
    val nameVariants: Set<String> = emptySet(),
    val wholePhrases: Set<String> = setOf(element = name),
) {
    init {
        require(
            value = greeting.any(predicate = Char::isLetterOrDigit) && name.any(predicate = Char::isLetterOrDigit),
        ) {
            "A wake phrase requires a greeting and a name"
        }
    }
}
