package com.keltam.kore.speech

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Preset silence durations for ending a turn. */
public enum class VoiceSilenceLength(
    public val base: Duration,
) {
    Short(base = 1_400.milliseconds),
    Normal(base = 2.seconds),
    Long(base = 3.seconds),
    ;

    public companion object {
        /** Restores the saved duration by name. Defaults to normal for missing or unknown names. */
        public fun fromName(name: String?): VoiceSilenceLength = entries.firstOrNull { it.name == name } ?: Normal
    }
}

/** Base timeout for ending a turn and adjustment based on how the utterance ends. */
public data class VoiceSilence(
    val base: Duration = VoiceSilenceLength.Normal.base,
) {
    /**
     * Computes the timeout for [text] using punctuation in all languages and word lists for English and Spanish based
     * on [languageTag].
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

        /** Maximum wait for the end of speech. */
        public val MaxSilence: Duration = 6.seconds
    }
}

/** Utterance ending used to adjust [VoiceSilence]. */
private enum class SpeechEnding { Open, Closed, Neutral }

/**
 * Classifies the end of [text]. Check the last word first because even “with.” suggests more speech. Short lists
 * keep the default timeout for uncertain cases.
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
    val language = languageTag.substringBefore(delimiter = '-').lowercase()
    val openWords = when (language) {
        "en" -> ENGLISH_OPEN_WORDS
        "es" -> SPANISH_OPEN_WORDS
        else -> emptySet()
    }
    val closingPhrases = when (language) {
        "en" -> ENGLISH_CLOSING_PHRASES
        "es" -> SPANISH_CLOSING_PHRASES
        else -> emptyList()
    }
    val words = trimmed
        .lowercase()
        .split(' ', '\n', '\t')
        .map {
            word ->
            word.trim { !it.isLetter() }
        }.filter { it.isNotEmpty() }
    return when {
        words.lastOrNull() in openWords -> SpeechEnding.Open
        trimmed.last() == '?' || trimmed.last() == '!' -> SpeechEnding.Closed
        closingPhrases.any { phrase -> words.endsWith(phrase = phrase) } -> SpeechEnding.Closed
        else -> SpeechEnding.Neutral
    }
}

private fun List<String>.endsWith(phrase: List<String>): Boolean =
    size >= phrase.size && takeLast(n = phrase.size) == phrase

/** Connectors, articles, prepositions and fillers that suggest more speech. */
private val SPANISH_OPEN_WORDS = setOf(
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

/** Phrases that typically end a request. */
private val SPANISH_CLOSING_PHRASES = listOf(
    listOf(element = "gracias"),
    listOf("por", "favor"),
    listOf("eso", "es", "todo"),
    listOf("eso", "sería", "todo"),
    listOf("nada", "más"),
    listOf("ya", "está"),
    listOf(element = "listo"),
)

private val ENGLISH_OPEN_WORDS = setOf(
    "and",
    "or",
    "nor",
    "but",
    "although",
    "because",
    "if",
    "when",
    "while",
    "unless",
    "so",
    "then",
    "a",
    "an",
    "the",
    "my",
    "your",
    "our",
    "their",
    "its",
    "at",
    "by",
    "for",
    "from",
    "in",
    "into",
    "of",
    "on",
    "to",
    "with",
    "without",
    "between",
    "during",
    "through",
    "uh",
    "um",
    "hmm",
)

private val ENGLISH_CLOSING_PHRASES = listOf(
    listOf(element = "thanks"),
    listOf("thank", "you"),
    listOf(element = "please"),
    listOf("that's", "all"),
    listOf("that’s", "all"),
    listOf("that", "is", "all"),
    listOf("that's", "it"),
    listOf("that’s", "it"),
    listOf("nothing", "else"),
    listOf(element = "done"),
)
