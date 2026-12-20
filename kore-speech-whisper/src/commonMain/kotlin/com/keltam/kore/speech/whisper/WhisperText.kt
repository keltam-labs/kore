package com.keltam.kore.speech.whisper

/**
 * Cleans Whisper output before inserting it into the field. Removes non-speech markers such as `[music]`,
 * `[BLANK_AUDIO]`, `(laughter)`, `*applause*` and `♪`, as well as Amara.org subtitle credits that Whisper can
 * generate from silence or noise. Collapses whitespace and strips spaces before punctuation and stray leading
 * punctuation.
 */
internal object WhisperText {
    private val markers = Regex(pattern = """\[[^\]]*\]|\([^)]*\)|\*[^*]*\*|♪+""")
    private val englishCredit = Regex(
        pattern = """subtitles?\s+(?:made\s+)?by\s+(?:the\s+)?amara\.org\s+community\.?""",
        option = RegexOption.IGNORE_CASE,
    )
    private val englishVideoText = Regex(
        pattern = """(?:(?:thanks|thank you) for watching|please subscribe|""" +
            """subtitles? (?:made )?by [^.!?…]+(?:\.[^ .!?…]+)*)[.!?…]*""",
        option = RegexOption.IGNORE_CASE,
    )
    private val spanishCredit = Regex(
        pattern = """subt[ií]tulos?\s+(?:realizados\s+)?por\s+la\s+comunidad\s+de\s+amara\.org\.?""",
        option = RegexOption.IGNORE_CASE,
    )
    private val spaces = Regex(pattern = """\s+""")
    private val spaceBeforePunctuation = Regex(pattern = """\s+([,.;:!?…])""")
    private val leadingPunctuation = Regex(pattern = """^[\s,.;:]+""")

    /**
     * Usa el idioma base [language] de [SpeechLocales]. En inglés, Whisper puede inventar despedidas de video
     * y créditos al oír ruido. Solo se descartan si ocupan toda la transcripción, salvo el crédito conocido de
     * Amara. Así se conservan pedidos como “Please subscribe me to alerts” y agradecimientos como “Thank you.”
     * que pueden ser intencionales. Los demás idiomas conservan el filtro original de subtítulos en español.
     */
    fun clean(
        raw: String,
        language: String,
    ): String = raw
        .replace(
            regex = markers,
            replacement = " ",
        ).replace(
            regex = if (language == "en") englishCredit else spanishCredit,
            replacement = " ",
        ).replace(
            regex = spaces,
            replacement = " ",
        ).replace(
            regex = spaceBeforePunctuation,
            replacement = "$1",
        ).replace(
            regex = leadingPunctuation,
            replacement = "",
        ).trim()
        .let { text ->
            if (language == "en" && englishVideoText.matches(input = text)) "" else text
        }

    /**
     * Returns [text] or an empty string when Whisper echoes [hint] as its `initial_prompt` on quiet input. Require at
     * least [MIN_ECHO_WORDS] consecutive hint words to preserve short spoken commands such as “create a contact”.
     */
    fun withoutHintEcho(
        text: String,
        hint: String,
    ): String {
        val words = text.comparableWords()
        if (words.size < MIN_ECHO_WORDS) {
            return text
        }
        val isEcho = hint.comparableWords().windowed(size = words.size).any { it == words }
        return if (isEcho) "" else text
    }

    private fun String.comparableWords(): List<String> = lowercase()
        .split(regex = notLetters)
        .filter { it.isNotEmpty() }

    private val notLetters = Regex(pattern = """[^\p{L}]+""")

    private const val MIN_ECHO_WORDS = 5
}
