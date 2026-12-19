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

/** Crea el backend Whisper local para iOS. */
public object KoreSpeechWhisper {
    /**
     * Crea un reconocedor. La app declara `NSMicrophoneUsageDescription` en su Info.plist.
     * El modo de grabación puede interrumpir la reproducción durante el dictado. Al terminar,
     * se restaura la configuración de audio que cambió Whisper y la sesión sigue activa.
     * La app decide cuándo reanudar su reproducción o desactivar la sesión compartida.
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

    /** Crea un reconocedor de activación con el modelo y la captura locales de Whisper. */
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
