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
 * Captures with `AVAudioEngine` and sets the shared session to recording mode. Recording can interrupt host app
 * playback during dictation. Closing restores settings changed by Whisper. Since iOS hides the previous activation
 * state, the host app manages session deactivation and playback resumption.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class MicrophoneAudio {
    private val engine = AVAudioEngine()
    private val audioSession = AVAudioSession.sharedInstance()
    private var isTapInstalled = false

    /**
     * Previous category, mode and options to restore after dictation so the app can play audio again. Null if
     * unchanged.
     */
    private var previousSession: PreviousAudioSession? = null

    /** Starts microphone capture, passing buffers to [onBuffer] on the audio thread. Returns the error or null. */
    fun start(onBuffer: (AVAudioPCMBuffer) -> Unit): Throwable? {
        val previous = PreviousAudioSession(
            category = audioSession.category,
            mode = audioSession.mode,
            options = audioSession.categoryOptions,
        )
        if (previous.category != AVAudioSessionCategoryRecord || previous.mode != AVAudioSessionModeMeasurement ||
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

    /** Stops reading the microphone. */
    fun stop() {
        engine.stop()
        if (isTapInstalled) {
            engine.inputNode.removeTapOnBus(bus = BUS)
            isTapInstalled = false
        }
    }

    /** Stops capture and restores settings changed by [start]. */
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

    /** Runs an AVFoundation call that reports failure via `NSError` and returns the error or null. */
    private fun attempt(call: (CPointer<ObjCObjectVar<NSError?>>) -> Boolean): Throwable? = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (call(error.ptr)) {
            null
        } else {
            IllegalStateException(message = error.value?.localizedDescription ?: "Could not use the microphone")
        }
    }

    /** Audio session settings changed by [start] for restoration in [release]. */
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
