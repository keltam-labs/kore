package com.keltam.kore.speech

/** Evento de una colección de [SpeechRecognizer.listen]. */
public sealed interface SpeechEvent {
    /** El motor se prepara. [progress] va de 0 a 1 o es nulo si no se conoce. */
    public data class Preparing(
        val progress: Float? = null,
    ) : SpeechEvent

    /** El reconocedor está listo para escuchar. Este evento es opcional. */
    public data object Listening : SpeechEvent

    /** Nivel de entrada normalizado entre 0 y 1, cuando el motor lo ofrece. */
    public data class Level(
        val value: Float,
    ) : SpeechEvent

    /** La captura terminó y se está completando el resultado. */
    public data object Transcribing : SpeechEvent

    /** El motor detectó el fin del habla durante la sesión. */
    public data object SpeechEnded : SpeechEvent

    /** Transcripción provisional completa de esta sesión. [audio] contiene el tramo si el motor lo ofrece. */
    public data class Partial(
        val text: String,
        val audio: SpeechAudio?,
    ) : SpeechEvent {
        public constructor(text: String) : this(
            text = text,
            audio = null,
        )
    }

    /** Transcripción definitiva. Termina la sesión. [audio] contiene el tramo si el motor lo ofrece. */
    public data class Final(
        val text: String,
        val audio: SpeechAudio?,
    ) : SpeechEvent {
        public constructor(text: String) : this(
            text = text,
            audio = null,
        )
    }

    /** Fallo terminal de la sesión. */
    public data class Failure(
        val error: SpeechError,
    ) : SpeechEvent
}
