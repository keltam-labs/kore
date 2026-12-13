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
     * Solo emite texto en un [SpeechEvent.Final] que contiene la frase, salvo un [SpeechEvent.Partial]
     * con la frase sola al abrir la espera de la orden. El parcial reutiliza el evento de texto
     * provisional para avisar sin ampliar la API de eventos. Si vence la espera sin orden, el final
     * contiene la frase sola. Al cancelar se libera la captura.
     */
    public fun listen(wakeWord: WakeWord, languageTag: String): Flow<SpeechEvent>
}
