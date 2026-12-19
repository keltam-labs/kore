package com.keltam.kore.speech.whisper

/** Motor local desacoplado de la captura y del ciclo de vida de cada sesión. */
internal interface WhisperEngine {
    val isSupported: Boolean

    suspend fun prepare(onPreparing: (Float?) -> Unit)

    suspend fun cancelPreparation()

    suspend fun transcribe(
        samples: FloatArray,
        language: String,
        prompt: String,
    ): String

    /** Transcribe un tramo de activación y permite distinguir un fallo de escritura de su WAV. */
    suspend fun transcribeClip(
        samples: FloatArray,
        language: String,
    ): String = transcribe(
        samples = samples,
        language = language,
        prompt = "",
    )
}
