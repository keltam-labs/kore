package com.gucodero.kore.speech.whisper

/** Motor local desacoplado de la captura y del ciclo de vida de cada sesión. */
internal interface WhisperEngine {
    val isSupported: Boolean
    suspend fun prepare(onPreparing: (Float?) -> Unit)
    suspend fun cancelPreparation()
    suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String
}
