package com.keltam.kore.speech

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Duraciones de silencio predefinidas para cerrar un turno. */
public enum class VoiceSilenceLength(
    public val base: Duration,
) {
    Short(base = 1_400.milliseconds),
    Normal(base = 2.seconds),
    Long(base = 3.seconds),
    ;

    public companion object {
        /** La espera guardada con su nombre; sin nada guardado, o con un nombre que ya no existe, la normal. */
        public fun fromName(name: String?): VoiceSilenceLength = entries.firstOrNull { it.name == name } ?: Normal
    }
}

/** Tiempo base para cerrar un turno y ajuste según cómo termina la frase. */
public data class VoiceSilence(
    val base: Duration = VoiceSilenceLength.Normal.base,
) {
    /**
     * Calcula la espera para [text]. Usa signos de puntuación en cualquier idioma y
     * conectores en español cuando [languageTag] indica ese idioma.
     */
    public fun after(
        text: String,
        languageTag: String,
    ): Duration = when (
        endingOf(
            text = text,
            languageTag = languageTag,
        )
    ) {
        SpeechEnding.Open -> (base * OPEN_FACTOR).coerceAtMost(maximumValue = MaxSilence)
        SpeechEnding.Closed -> base * CLOSED_FACTOR
        SpeechEnding.Neutral -> base
    }

    public companion object {
        private const val OPEN_FACTOR = 1.75
        private const val CLOSED_FACTOR = 0.7

        /** El tope de la espera: nadie espera más que esto a que el micrófono note que ya no habla. */
        public val MaxSilence: Duration = 6.seconds
    }
}

/** Cómo termina una frase, para decidir cuánto esperar ([VoiceSilence]). */
private enum class SpeechEnding { Open, Closed, Neutral }

/**
 * Cómo termina [text]. Mira primero la última palabra: «con.» es incompleta aunque el reconocedor haya puesto el punto.
 * Las listas son cortas a propósito: una frase que no esté aquí espera lo normal, que es lo seguro.
 */
private fun endingOf(
    text: String,
    languageTag: String,
): SpeechEnding {
    val trimmed = text.trimEnd()
    if (trimmed.isEmpty()) {
        return SpeechEnding.Neutral
    }
    if (trimmed.endsWith(suffix = ",") || trimmed.endsWith(suffix = "…") || trimmed.endsWith(suffix = "...")) {
        return SpeechEnding.Open
    }
    val spanish = languageTag.substringBefore(delimiter = '-').equals(
        other = "es",
        ignoreCase = true,
    )
    val words = trimmed
        .lowercase()
        .split(' ', '\n', '\t')
        .map {
            word ->
            word.trim { !it.isLetter() }
        }.filter { it.isNotEmpty() }
    return when {
        spanish && words.lastOrNull() in OPEN_WORDS -> SpeechEnding.Open
        trimmed.last() == '?' || trimmed.last() == '!' -> SpeechEnding.Closed
        spanish && CLOSING_PHRASES.any { phrase -> words.endsWith(phrase = phrase) } -> SpeechEnding.Closed
        else -> SpeechEnding.Neutral
    }
}

private fun List<String>.endsWith(phrase: List<String>): Boolean =
    size >= phrase.size && takeLast(n = phrase.size) == phrase

/** Las palabras con que una frase no puede terminar: conectores, artículos, preposiciones y muletillas. */
private val OPEN_WORDS = setOf(
    "y",
    "e",
    "o",
    "u",
    "ni",
    "pero",
    "aunque",
    "porque",
    "pues",
    "que",
    "si",
    "como",
    "cuando",
    "donde",
    "entonces",
    "el",
    "la",
    "los",
    "las",
    "lo",
    "un",
    "una",
    "unos",
    "unas",
    "al",
    "del",
    "mi",
    "mis",
    "tu",
    "tus",
    "su",
    "sus",
    "a",
    "ante",
    "bajo",
    "con",
    "contra",
    "de",
    "desde",
    "durante",
    "en",
    "entre",
    "hacia",
    "hasta",
    "para",
    "por",
    "según",
    "sin",
    "sobre",
    "tras",
    "este",
    "esta",
    "eh",
    "em",
    "mmm",
    "digamos",
)

/** Con qué se termina claramente un pedido. */
private val CLOSING_PHRASES = listOf(
    listOf(element = "gracias"),
    listOf("por", "favor"),
    listOf("eso", "es", "todo"),
    listOf("eso", "sería", "todo"),
    listOf("nada", "más"),
    listOf("ya", "está"),
    listOf(element = "listo"),
)
