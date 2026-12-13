package com.keltam.kore.speech

/**
 * Frase de activación de una app. [greetings] y [nameVariants] amplían el saludo y el nombre.
 * Las [wholePhrases] solo cuentan cuando son toda la transcripción. [phraseHint] orienta al motor.
 */
public data class WakeWord(
    val greeting: String,
    val name: String,
    val greetings: Set<String> = emptySet(),
    val nameVariants: Set<String> = emptySet(),
    val wholePhrases: Set<String> = setOf(name),
    val phraseHint: String = "$greeting $name",
) {
    init {
        require(greeting.any(Char::isLetterOrDigit) && name.any(Char::isLetterOrDigit)) {
            "La frase de activación requiere un saludo y un nombre"
        }
    }
}
