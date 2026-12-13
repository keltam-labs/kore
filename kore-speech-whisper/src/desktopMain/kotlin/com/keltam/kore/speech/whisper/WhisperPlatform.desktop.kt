package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.WakeWordRecognizer
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem

/** Crea el backend Whisper local para Desktop. */
public object KoreSpeechWhisper {
    /** Crea un reconocedor con la entrada de audio de Java Sound. */
    public fun recognizer(config: WhisperConfig = WhisperConfig()): WhisperSpeechRecognizer =
        WhisperSpeechRecognizer(
            engine = WhisperRuntime.engine(config, turboModel, SpeechModelFiles.defaultDirectory()),
            microphone = DesktopMicrophone,
            prompt = config.prompt,
        )

    /** Crea un reconocedor de activación con el modelo y la captura locales de Whisper. */
    public fun wakeWordRecognizer(config: WhisperConfig = WhisperConfig()): WakeWordRecognizer =
        recognizer(config).wakeWordRecognizer()
}

internal actual fun isWhisperSupported(): Boolean =
    isWhisperSupported(System.getProperty("os.name").orEmpty(), System.getProperty("os.arch").orEmpty())

/** Plataformas Desktop para las que Llamatik incluye un binario nativo. */
internal fun isWhisperSupported(osName: String, osArch: String): Boolean {
    val os = osName.lowercase()
    val arch = osArch.lowercase()
    val isX64 = arch == "amd64" || arch == "x86_64"
    return when {
        os.contains("mac") -> arch == "aarch64" || arch == "arm64"
        os.contains("windows") || os.contains("linux") -> isX64
        else -> false
    }
}

internal actual fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp, configure)
internal actual fun isNativeLoadFailure(error: Throwable): Boolean = error is LinkageError

internal actual val whisperFileSystem: FileSystem get() = FileSystem.SYSTEM
