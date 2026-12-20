package com.keltam.kore.speech.whisper

/** Local engine independent of capture and session lifecycles. */
internal interface WhisperEngine {
    val isSupported: Boolean

    suspend fun prepare(onPreparing: (Float?) -> Unit)

    suspend fun cancelPreparation()

    suspend fun transcribe(
        samples: FloatArray,
        language: String,
        prompt: String,
    ): String

    /** Transcribes a wake clip and distinguishes failures writing its WAV file. */
    suspend fun transcribeClip(
        samples: FloatArray,
        language: String,
    ): String = transcribe(
        samples = samples,
        language = language,
        prompt = "",
    )
}
