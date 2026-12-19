package com.keltam.kore.speech

/**
 * Frase de activación de una app. [greetings] y [nameVariants] amplían el saludo y el nombre.
 * Las [wholePhrases] solo cuentan cuando son toda la transcripción. Si se añade una orden
 * en otro tramo, el reconocedor puede usar [greeting] y [name] en el texto final.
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
            "La frase de activación requiere un saludo y un nombre"
        }
    }
}
