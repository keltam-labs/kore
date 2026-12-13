package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow

/** Escucha una activación en el dispositivo. */
public interface WakeWordRecognizer {
    /** Última disponibilidad conocida del motor. */
    public val availability: SpeechAvailability

    /** Comprueba la disponibilidad sin abrir el micrófono. */
    public suspend fun checkAvailability(): SpeechAvailability = availability

    /**
     * Abre una escucha con el idioma BCP 47 [languageTag] hasta detectar [wakeWord] o fallar.
     * Solo emite texto en un [SpeechEvent.Final] que contiene la frase. Al cancelar se libera la captura.
     */
    public fun listen(wakeWord: WakeWord, languageTag: String): Flow<SpeechEvent>
}
