package com.keltam.kore.speech

/**
 * Cambio del modo voz. [utterance] contiene la frase del turno cuando este termina.
 * [retryError] avisa del fallo de la sesión de escucha antes de reintentar.
 * [audio] es el PCM del evento de reconocimiento. Al entregar un turno con varias sesiones,
 * corresponde al último final que aportó texto.
 */
public data class VoiceModeUpdate(
    val state: VoiceModeState,
    val utterance: String? = null,
    val ended: VoiceModeEnd? = null,
    val retryError: SpeechError? = null,
    val audio: SpeechAudio? = null,
) {
    @Deprecated(
        message = "Firma de compatibilidad binaria",
        level = DeprecationLevel.HIDDEN,
    )
    public constructor(
        state: VoiceModeState,
        utterance: String? = null,
        ended: VoiceModeEnd? = null,
        retryError: SpeechError? = null,
    ) : this(
        state = state,
        utterance = utterance,
        ended = ended,
        retryError = retryError,
        audio = null,
    )

    @Deprecated(
        message = "Firma de compatibilidad binaria",
        level = DeprecationLevel.HIDDEN,
    )
    public fun copy(
        state: VoiceModeState = this.state,
        utterance: String? = this.utterance,
        ended: VoiceModeEnd? = this.ended,
        retryError: SpeechError? = this.retryError,
    ): VoiceModeUpdate = VoiceModeUpdate(
        state = state,
        utterance = utterance,
        ended = ended,
        retryError = retryError,
        audio = audio,
    )
}

/** Por qué se apagó solo el modo voz. */
public sealed interface VoiceModeEnd {
    /** Pasó el tiempo de espera escuchando sin que el usuario hablara. */
    public data object Idle : VoiceModeEnd

    /** El reconocedor falló con algo que no es «no se oyó nada» (sin permiso, sin red, el micrófono mudo…). */
    public data class Failed(
        val error: SpeechError,
    ) : VoiceModeEnd
}
