package com.gucodero.kore.speech

/**
 * Estado del turno, con el nivel y texto disponibles durante la escucha.
 */
public data class VoiceModeState(
    val isOn: Boolean = false,
    val phase: VoiceModePhase = VoiceModePhase.Off,
    val level: Float? = null,
    val heard: String = "",
    val progress: Float? = null,
)

/** Qué hace el modo voz. */
public enum class VoiceModePhase {
    /** Apagado. */
    Off,

    /** Prepara el reconocedor antes de escuchar. */
    Preparing,

    /** Escucha: el usuario puede hablar. */
    Listening,

    /** El usuario hizo una pausa: se cierra la frase. */
    Transcribing,

    /** Se envió la frase y se espera la respuesta: el micrófono está cerrado hasta `resume`. */
    Paused,
}
