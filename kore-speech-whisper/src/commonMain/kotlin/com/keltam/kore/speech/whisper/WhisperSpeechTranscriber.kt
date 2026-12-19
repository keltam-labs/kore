package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
        val language = SpeechLocales.whisperLanguage(tag = languageTag)
            ?: return Result.failure(exception = IllegalArgumentException("Whisper no admite el idioma «$languageTag»"))
        if (samples.isEmpty()) {
            return Result.success(value = "")
        }
        return try {
            try {
                engine.prepare(onPreparing = onPreparing)
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw cancelledModelPreparation(cause = cancelled)
            }
            val text = buildList {
                var start = 0
                while (start < samples.size) {
                    val end = start + minOf(
                        a = samples.size - start,
                        b = WhisperAudio.WINDOW_SAMPLES,
                    )
                    val chunk = samples.copyOfRange(
                        fromIndex = start,
                        toIndex = end,
                    )
                    if (chunk.any { it != 0f }) {
                        add(
                            element = engine.transcribe(
                                samples = chunk,
                                language = language,
                                prompt = prompt,
                            ),
                        )
                    }
                    start = end
                }
            }.filter(predicate = String::isNotBlank).joinToString(separator = " ")
            Result.success(value = text)
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(exception = cancelled)
        } catch (error: Exception) {
            Result.failure(exception = error)
        }
    }
}
