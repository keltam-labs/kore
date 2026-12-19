package com.keltam.kore.speech

/** Estado de la escucha de activación. */
public sealed interface WakeWordState {
    /** El detector está apagado. [error] indica si la sesión terminó con un fallo. */
    public data class Off(
        val error: SpeechError? = null,
    ) : WakeWordState

    /** El detector se prepara para escuchar. [progress] va de 0 a 1 cuando se conoce. */
    public data class Preparing(
        val progress: Float? = null,
    ) : WakeWordState

    /** El detector escucha con el micrófono abierto. */
    public data object Listening : WakeWordState

    /**
     * El detector reconoce la frase sola y mantiene el micrófono abierto para la orden.
     * [text] y [audio] corresponden al tramo de activación.
     */
    public data class AwaitingCommand(
        val text: String,
        val audio: SpeechAudio? = null,
    ) : WakeWordState
}
