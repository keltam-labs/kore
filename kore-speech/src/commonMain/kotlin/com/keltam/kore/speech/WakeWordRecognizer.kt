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
     * tramo en que se oyó la frase, que puede incluir palabras previas a ella; el final lleva ese texto y,
     * si la orden se oyó después, le añade la orden. El parcial reutiliza el evento de texto provisional
     * para avisar sin ampliar la API de eventos. Si vence la espera sin orden, el final no trae orden. Si
     * el motor ofrece audio, ambos eventos llevan el PCM del tramo en que se oyó la frase (con la orden
     * solo si vino en ese mismo tramo), no el de una orden oída después. Al cancelar se libera la captura.
     */
    public fun listen(wakeWord: WakeWord, languageTag: String): Flow<SpeechEvent>
}
