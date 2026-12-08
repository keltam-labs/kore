package com.gucodero.kore.speech.whisper

import kotlinx.coroutines.CancellationException

/** Transcribe PCM mono de 16 kHz normalizado entre −1 y 1, sin abrir el micrófono. */
public class WhisperSpeechTranscriber internal constructor(
    private val engine: WhisperEngine,
    private val prompt: String,
) {
    /** Transcribe [samples] por ventanas. Devuelve un resultado vacío si no se reconoce texto. */
    public suspend fun transcribe(
        samples: FloatArray,
        languageTag: String,
        onPreparing: (Float?) -> Unit = {},
    ): Result<String> {
        val language = SpeechLocales.whisperLanguage(languageTag)
            ?: return Result.failure(IllegalArgumentException("Whisper no admite el idioma «$languageTag»"))
        if (samples.isEmpty()) return Result.success("")
        return try {
            engine.prepare(onPreparing)
            val text = buildList {
                var start = 0
                while (start < samples.size) {
                    val end = start + minOf(samples.size - start, WhisperAudio.WINDOW_SAMPLES)
                    val chunk = samples.copyOfRange(start, end)
                    if (chunk.any { it != 0f }) add(engine.transcribe(chunk, language, prompt))
                    start = end
                }
            }.filter(String::isNotBlank).joinToString(" ")
            Result.success(text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
