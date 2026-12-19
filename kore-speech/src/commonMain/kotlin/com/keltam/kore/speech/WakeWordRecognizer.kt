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
     * al abrir la espera de la orden, cuando el tramo trae la frase sin orden. El parcial lleva el texto del
     * tramo en que se oyó la frase, incluidas las posibles palabras previas. Si la orden llega después,
     * el final puede reconstruir la frase con [WakeWord.greeting] y [WakeWord.name] para que se reconozca
     * la orden. Si vence la espera sin orden, el final conserva el texto del parcial.
     * Si el motor ofrece audio, el parcial lleva el PCM original del tramo de activación. El final
     * añade el PCM de los tramos que aportan la orden, sin alterar el audio al reconstruir el texto.
     * Al cancelar se libera la captura.
     */
    public fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent>
}
