package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.WakeWordRecognizer
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem

/** Creates the local Whisper backend for Desktop. */
public object KoreSpeechWhisper {
    /** Creates a recognizer with Java Sound input. */
    public fun recognizer(config: WhisperConfig = WhisperConfig()): WhisperSpeechRecognizer = WhisperSpeechRecognizer(
        engine = WhisperRuntime.engine(
            config = config,
            defaultModel = turboModel,
            defaultDirectory = SpeechModelFiles.defaultDirectory(),
        ),
        microphone = DesktopMicrophone,
        prompt = config.prompt,
    )

    /** Creates a wake word recognizer using local Whisper capture and inference. */
    public fun wakeWordRecognizer(config: WhisperConfig = WhisperConfig()): WakeWordRecognizer =
        recognizer(config = config).wakeWordRecognizer()
}

internal actual fun isWhisperSupported(): Boolean = isWhisperSupported(
    osName = System.getProperty("os.name").orEmpty(),
    osArch = System.getProperty("os.arch").orEmpty(),
)

/** Desktop platforms with native binaries bundled by Llamatik. */
internal fun isWhisperSupported(
    osName: String,
    osArch: String,
): Boolean {
    val os = osName.lowercase()
    val arch = osArch.lowercase()
    val isX64 = arch == "amd64" || arch == "x86_64"
    return when {
        os.contains(other = "mac") -> arch == "aarch64" || arch == "arm64"
        os.contains(other = "windows") || os.contains(other = "linux") -> isX64
        else -> false
    }
}

internal actual fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(
    engineFactory = OkHttp,
    block = configure,
)

internal actual fun isNativeLoadFailure(error: Throwable): Boolean = error is LinkageError

internal actual val whisperFileSystem: FileSystem get() = FileSystem.SYSTEM
