package com.keltam.kore.speech.whisper

/**
 * Limpia el texto que devuelve Whisper antes de dejarlo en el campo:
 *
 * - Quita las marcas de lo que no es habla: `[música]`, `[BLANK_AUDIO]`, `(risas)`, `*aplausos*`, `♪`.
 * - Quita la frase que Whisper inventa con silencio o ruido en espanol («Subtítulos realizados por la
 *   comunidad de Amara.org»): viene de los subtitulos con que se entreno, nadie la dicta.
 * - Junta los espacios dobles, quita el espacio antes de `, . ; : ! ? …` (queda al quitar una marca) y
 *   la puntuacion suelta al empezar.
 */
internal object WhisperText {
    private val markers = Regex("""\[[^\]]*\]|\([^)]*\)|\*[^*]*\*|♪+""")
    private val amara = Regex(
        """subt[ií]tulos?\s+(?:realizados\s+)?por\s+la\s+comunidad\s+de\s+amara\.org\.?""",
        RegexOption.IGNORE_CASE,
    )
    private val spaces = Regex("""\s+""")
    private val spaceBeforePunctuation = Regex("""\s+([,.;:!?…])""")
    private val leadingPunctuation = Regex("""^[\s,.;:]+""")

    /** El texto de los segmentos de una transcripcion, limpio. */
    fun clean(raw: String): String = raw
        .replace(markers, " ")
        .replace(amara, " ")
        .replace(spaces, " ")
        .replace(spaceBeforePunctuation, "$1")
        .replace(leadingPunctuation, "")
        .trim()

    /**
     * [text], o vacío si es un eco de la pista ([hint]): con casi nada que oír, Whisper copia el `initial_prompt`. Un eco
     * tiene al menos [MIN_ECHO_WORDS] palabras seguidas de la pista: un comando corto como «crea un contacto» está en ella
     * y se dijo de verdad.
     */
    fun withoutHintEcho(
        text: String,
        hint: String,
    ): String {
        val words = text.comparableWords()
        if (words.size < MIN_ECHO_WORDS) {
            return text
        }
        val isEcho = hint.comparableWords().windowed(words.size).any { it == words }
        return if (isEcho) "" else text
    }

    private fun String.comparableWords(): List<String> = lowercase().split(notLetters).filter { it.isNotEmpty() }

    private val notLetters = Regex("""[^\p{L}]+""")

    private const val MIN_ECHO_WORDS = 5
}
