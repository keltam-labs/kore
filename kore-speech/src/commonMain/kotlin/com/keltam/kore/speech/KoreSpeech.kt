package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Entry point for speech in Kore. */
public object KoreSpeech {
    /** Returns the browser recognizer on Web. Other targets require a backend. */
    public fun recognizer(): SpeechRecognizer = platformSpeechRecognizer()

    /** Checks wake word availability in the base module. Android, iOS and Desktop require a backend. */
    public fun wakeWordRecognizer(): WakeWordRecognizer =
        UnavailableWakeWordRecognizer(reason = platformWakeWordUnavailableReason())
}

internal expect fun platformSpeechRecognizer(): SpeechRecognizer

internal expect fun platformWakeWordUnavailableReason(): SpeechUnavailableReason

internal object UnavailableSpeechRecognizer : SpeechRecognizer {
    override val availability: SpeechAvailability.Unavailable =
        SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.BackendNotConfigured)

    override fun listen(languageTag: String): Flow<SpeechEvent> {
        requireLanguageTag(languageTag = languageTag)
        return flowOf(value = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = availability.reason)))
    }

    override fun stop() = Unit
}

private class UnavailableWakeWordRecognizer(
    reason: SpeechUnavailableReason,
) : WakeWordRecognizer {
    override val availability: SpeechAvailability.Unavailable = SpeechAvailability.Unavailable(reason = reason)

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> {
        requireLanguageTag(languageTag = languageTag)
        return flowOf(value = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = availability.reason)))
    }
}

/**
 * Validates BCP 47 syntax for speech backends. Each engine decides which tags it supports.
 *
 * @throws IllegalArgumentException if the tag syntax is invalid.
 */
public fun requireLanguageTag(languageTag: String) {
    require(
        value = languageTag.matches(regex = LanguageTagShape) ||
            (languageTag.all { it.code < 128 } && languageTag.lowercase() in GrandfatheredLanguageTags),
    ) {
        "A BCP 47 language tag is required"
    }
}

private const val PRIVATE_USE = "[xX](?:-[A-Za-z0-9]{1,8})+"

private val LanguageTagShape = Regex(
    // Anchor the pattern because JS matches may stop at the first, shorter alternative.
    pattern = "^(?:(?:[A-Za-z]{2,3}(?:-[A-Za-z]{3}){0,3}|[A-Za-z]{4,8})" + // language and extlang
        "(?:-[A-Za-z]{4})?" + // script
        "(?:-(?:[A-Za-z]{2}|[0-9]{3}))?" + // region
        "(?:-(?:[A-Za-z0-9]{5,8}|[0-9][A-Za-z0-9]{3}))*" + // variants
        "(?:-[0-9A-WY-Za-wy-z](?:-[A-Za-z0-9]{2,8})+)*" + // extensions
        "(?:-$PRIVATE_USE)?|$PRIVATE_USE)$",
)

private val GrandfatheredLanguageTags = setOf(
    "art-lojban",
    "cel-gaulish",
    "en-gb-oed",
    "i-ami",
    "i-bnn",
    "i-default",
    "i-enochian",
    "i-hak",
    "i-klingon",
    "i-lux",
    "i-mingo",
    "i-navajo",
    "i-pwn",
    "i-tao",
    "i-tay",
    "i-tsu",
    "no-bok",
    "no-nyn",
    "sgn-be-fr",
    "sgn-be-nl",
    "sgn-ch-de",
    "zh-guoyu",
    "zh-hakka",
    "zh-min",
    "zh-min-nan",
    "zh-xiang",
)
