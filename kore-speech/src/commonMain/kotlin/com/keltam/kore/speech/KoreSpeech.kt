package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Punto de entrada de la voz en Kore. */
public object KoreSpeech {
    /** Devuelve el reconocedor del navegador en Web. Los demás destinos requieren un backend. */
    public fun recognizer(): SpeechRecognizer = platformSpeechRecognizer()

    /** Permite consultar la disponibilidad de activación del módulo base. Android, iOS y Desktop requieren un backend. */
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
 * Valida la sintaxis BCP 47 para los backends de voz. Cada motor decide qué etiquetas admite.
 *
 * @throws IllegalArgumentException si la etiqueta tiene una sintaxis inválida.
 */
public fun requireLanguageTag(languageTag: String) {
    require(
        value = languageTag.matches(regex = LanguageTagShape) ||
            (languageTag.all { it.code < 128 } && languageTag.lowercase() in GrandfatheredLanguageTags),
    ) {
        "Se requiere una etiqueta de idioma BCP 47"
    }
}

private const val PRIVATE_USE = "[xX](?:-[A-Za-z0-9]{1,8})+"

private val LanguageTagShape = Regex(
    // Anclada: en JS `matches` no ancla y la primera coincidencia de una alternativa puede quedarse corta.
    pattern = "^(?:(?:[A-Za-z]{2,3}(?:-[A-Za-z]{3}){0,3}|[A-Za-z]{4,8})" + // idioma y extlang
        "(?:-[A-Za-z]{4})?" + // escritura
        "(?:-(?:[A-Za-z]{2}|[0-9]{3}))?" + // región
        "(?:-(?:[A-Za-z0-9]{5,8}|[0-9][A-Za-z0-9]{3}))*" + // variantes
        "(?:-[0-9A-WY-Za-wy-z](?:-[A-Za-z0-9]{2,8})+)*" + // extensiones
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
