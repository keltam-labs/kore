package com.keltam.kore.speech.whisper

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptions
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.setActive
import platform.Foundation.NSError

/**
 * Captura con `AVAudioEngine` y configura la sesión compartida en modo de grabación.
 * Durante el dictado, la categoría de grabación puede interrumpir la reproducción de la app
 * anfitriona. Al cerrar, se restaura la configuración previa si Whisper la cambió. iOS no
 * expone el estado de activación previo, por lo que la app anfitriona gestiona la desactivación
 * de su sesión y la reanudación de la reproducción.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class MicrophoneAudio {
    private val engine = AVAudioEngine()
    private val audioSession = AVAudioSession.sharedInstance()
    private var isTapInstalled = false

    /**
     * La categoria, el modo y las opciones que tenia la sesion de audio antes de dictar: al terminar se
     * devuelven, para no dejar la app en solo grabacion (sin sonido ni reproduccion). Null si no se cambio.
     */
    private var previousSession: PreviousAudioSession? = null

    /** Empieza a leer el microfono y pasa cada buffer a [onBuffer], en el hilo de audio. Devuelve el fallo, o null. */
    fun start(onBuffer: (AVAudioPCMBuffer) -> Unit): Throwable? {
        val previous = PreviousAudioSession(
            category = audioSession.category,
            mode = audioSession.mode,
            options = audioSession.categoryOptions,
        )
        if (previous.category != AVAudioSessionCategoryRecord ||
            previous.mode != AVAudioSessionModeMeasurement ||
            previous.options != 0uL
        ) {
            attempt { error ->
                audioSession.setCategory(
                    category = AVAudioSessionCategoryRecord,
                    mode = AVAudioSessionModeMeasurement,
                    options = 0u,
                    error = error,
                )
            }?.let { return it }
            previousSession = previous
        }
        attempt { error ->
            audioSession.setActive(
                active = true,
                withOptions = 0u,
                error = error,
            )
        }?.let { return it }
        val input = engine.inputNode
        val format = input.outputFormatForBus(bus = BUS)
        if (format.sampleRate <= 0 || format.channelCount == 0u) {
            return NoMicrophoneException()
        }
        input.installTapOnBus(
            bus = BUS,
            bufferSize = BUFFER_SIZE,
            format = format,
        ) { buffer, _ -> buffer?.let(block = onBuffer) }
        isTapInstalled = true
        engine.prepare()
        return attempt { error -> engine.startAndReturnError(outError = error) }
    }

    /** Deja de leer el microfono. */
    fun stop() {
        engine.stop()
        if (isTapInstalled) {
            engine.inputNode.removeTapOnBus(bus = BUS)
            isTapInstalled = false
        }
    }

    /** Detiene la captura y restaura la configuración que cambió [start]. */
    fun release() {
        stop()
        previousSession?.let { previous ->
            audioSession.setCategory(
                category = previous.category,
                mode = previous.mode,
                options = previous.options,
                error = null,
            )
        }
        previousSession = null
    }

    /** Corre una llamada de AVFoundation que avisa el fallo con un `NSError`; devuelve el fallo o null. */
    private fun attempt(call: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean): Throwable? = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (call(error.ptr)) {
            null
        } else {
            IllegalStateException(message = error.value?.localizedDescription ?: "No se pudo usar el microfono")
        }
    }

    /** Lo que [start] cambia de la sesion de audio, para devolverlo en [release]. */
    private class PreviousAudioSession(
        val category: String?,
        val mode: String?,
        val options: AVAudioSessionCategoryOptions,
    )

    private companion object {
        const val BUS: ULong = 0u
        const val BUFFER_SIZE: UInt = 1024u
    }
}
