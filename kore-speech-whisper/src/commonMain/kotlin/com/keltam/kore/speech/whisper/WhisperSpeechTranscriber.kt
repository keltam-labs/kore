package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Transcribes 16 kHz mono PCM normalized between -1 and 1 without opening the microphone. */
public class WhisperSpeechTranscriber internal constructor(
    private val engine: WhisperEngine,
    private val prompt: String,
) {
    /** Transcribes [samples] in windows. Returns an empty result when no text is recognized. */
    public suspend fun transcribe(
        samples: FloatArray,
        languageTag: String,
        onPreparing: (Float?) -> Unit = {},
    ): Result<String> {
        val language = SpeechLocales.whisperLanguage(tag = languageTag)
            ?: return Result.failure(exception = IllegalArgumentException("Unsupported language '$languageTag'"))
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
