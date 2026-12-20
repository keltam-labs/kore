package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.WakeWordRecognizer
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/** Creates the local Whisper backend for iOS. */
public object KoreSpeechWhisper {
    /**
     * Creates a recognizer. Declare `NSMicrophoneUsageDescription` in Info.plist. Recording may interrupt playback
     * during dictation. Whisper restores any settings it changed and leaves the session active. The app decides when
     * to resume playback or deactivate the shared session.
     */
    @OptIn(ExperimentalForeignApi::class)
    public fun recognizer(config: WhisperConfig = WhisperConfig()): WhisperSpeechRecognizer {
        val cache = NSSearchPathForDirectoriesInDomains(
            directory = NSCachesDirectory,
            domainMask = NSUserDomainMask,
            expandTilde = true,
        ).first() as String
        return WhisperSpeechRecognizer(
            engine = WhisperRuntime.engine(
                config = config,
                defaultModel = smallModel,
                defaultDirectory = "$cache/kore-speech/whisper",
            ),
            microphone = iosMicrophone,
            prompt = config.prompt,
            permissionGranted = { IosMicrophonePermission.isGranted() },
        )
    }

    /** Creates a wake word recognizer using local Whisper capture and inference. */
    public fun wakeWordRecognizer(config: WhisperConfig = WhisperConfig()): WakeWordRecognizer =
        recognizer(config = config).wakeWordRecognizer()
}

private val iosMicrophone = IosPcmMicrophone()

internal actual fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(
    engineFactory = Darwin,
    block = configure,
)

internal actual fun isWhisperSupported(): Boolean = true

internal actual fun isNativeLoadFailure(error: Throwable): Boolean = false

internal actual val whisperFileSystem: FileSystem get() = FileSystem.SYSTEM
