package com.keltam.kore.speech.whisper

import com.llamatik.core.platform.WhisperBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import kotlin.random.Random

/** Adapta las pasadas de Whisper al puente nativo de Llamatik mediante WAV temporales. */
internal class LlamatikWhisperEngine(
    private val store: WhisperModelStore,
    scope: CoroutineScope,
    override val isSupported: Boolean,
) : WhisperEngine {
    private val model = SharedModel(scope) { onProgress ->
        if (!isSupported) {
            throw WhisperUnsupportedException()
        }
        var downloaded = false
        store.prepare { progress ->
            downloaded = progress == 1f
            onProgress(ModelPreparation.Downloading(progress))
        }
        onProgress(ModelPreparation.Loading(downloaded))
        withContext(nativeDispatcher) { loadModel() }
    }

    override suspend fun prepare(onPreparing: (Float?) -> Unit) = model.get { stage ->
        onPreparing((stage as? ModelPreparation.Downloading)?.progress)
    }

    override suspend fun cancelPreparation() = model.cancel()

    override suspend fun transcribe(
        samples: FloatArray,
        language: String,
        prompt: String,
    ): String = try {
        transcribeWav(samples, language, prompt)
    } catch (error: WhisperWavWriteException) {
        throw error.ioError
    }

    override suspend fun transcribeClip(
        samples: FloatArray,
        language: String,
    ): String = transcribeWav(
        samples,
        language,
        prompt = "",
    )

    private suspend fun transcribeWav(
        samples: FloatArray,
        language: String,
        prompt: String,
    ): String {
        prepare {}
        return withContext(nativeDispatcher) {
            loadModel()
            val files = store.files
            val wav = store.temporaryDirectory / "${Random.nextLong().toULong()}.wav"
            try {
                try {
                    files.createDirectories(store.temporaryDirectory)
                    files
                        .sink(
                            wav,
                            mustCreate = true,
                        ).buffer()
                        .use { sink ->
                            sink.write(WhisperAudio.toWav(WhisperAudio.padToMinimum(samples)))
                        }
                } catch (error: IOException) {
                    throw WhisperWavWriteException(error)
                }
                val raw = bridgeCall { WhisperBridge.transcribeWav(wav.toString(), language, prompt) }
                if (raw.startsWith("ERROR:")) {
                    throw WhisperClipInferenceException(raw)
                }
                WhisperText.withoutHintEcho(
                    text = WhisperText.clean(raw),
                    hint = prompt,
                )
            } finally {
                try {
                    files.delete(wav)
                } catch (_: IOException) {
                    // Un fallo de limpieza no oculta el resultado de la pasada.
                }
            }
        }
    }

    private fun loadModel() {
        if (loadedPath == store.modelPath) {
            return
        }
        bridgeCall {
            if (loadedPath != null) {
                WhisperBridge.release()
            }
            loadedPath = null
            if (!WhisperBridge.initModel(store.modelPath.toString())) {
                throw ModelDownloadException("Whisper no pudo cargar el modelo verificado")
            }
            loadedPath = store.modelPath
        }
    }

    private inline fun <T> bridgeCall(call: () -> T): T = try {
        call()
    } catch (error: Throwable) {
        if (isNativeLoadFailure(error)) {
            throw WhisperUnsupportedException(error)
        }
        throw error
    }

    private companion object {
        // El contexto nativo es global. Cargar y transcribir deben compartir la misma cola.
        val nativeDispatcher = Dispatchers.IO.limitedParallelism(1)
        var loadedPath: Path? = null
    }
}
