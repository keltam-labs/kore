package com.gucodero.kore.speech

/**
 * Cambio del modo voz. [utterance] contiene la frase del turno cuando este termina.
 * [retryError] avisa del fallo de la sesión de escucha antes de reintentar.
 */
public data class VoiceModeUpdate(
    val state: VoiceModeState,
    val utterance: String? = null,
    val ended: VoiceModeEnd? = null,
    val retryError: SpeechError? = null,
)

/** Por qué se apagó solo el modo voz. */
public sealed interface VoiceModeEnd {

    /** Pasó el tiempo de espera escuchando sin que el usuario hablara. */
    public data object Idle : VoiceModeEnd

    /** El reconocedor falló con algo que no es «no se oyó nada» (sin permiso, sin red, el micrófono mudo…). */
    public data class Failed(val error: SpeechError) : VoiceModeEnd
}
