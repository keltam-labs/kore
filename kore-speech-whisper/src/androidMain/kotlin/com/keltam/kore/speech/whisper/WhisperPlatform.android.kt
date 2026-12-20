package com.keltam.kore.speech.whisper

import android.content.Context
import android.os.Build
import com.keltam.kore.speech.WakeWordRecognizer
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem

/** Creates the local Whisper backend for Android. */
public object KoreSpeechWhisper {
    /** Creates a recognizer with the application context and supplied cache settings. */
    public fun recognizer(
        context: Context,
        config: WhisperConfig = WhisperConfig(),
    ): WhisperSpeechRecognizer {
        val app = context.applicationContext
        return WhisperSpeechRecognizer(
            engine = WhisperRuntime.engine(
                config = config,
                defaultModel = smallModel,
                defaultDirectory = app.cacheDir.resolve(relative = "kore-speech/whisper").path,
            ),
            microphone = AndroidPcmMicrophone(context = app),
            prompt = config.prompt,
            permissionGranted = { hasMicrophonePermission(context = app) },
        )
    }

    /** Creates a wake word recognizer using local Whisper capture and inference. */
    public fun wakeWordRecognizer(
        context: Context,
        config: WhisperConfig = WhisperConfig(),
    ): WakeWordRecognizer = recognizer(
        context = context,
        config = config,
    ).wakeWordRecognizer()
}

internal actual fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(
    engineFactory = OkHttp,
    block = configure,
)

internal actual fun isWhisperSupported(): Boolean = isWhisperSupported(abis = Build.SUPPORTED_ABIS)

// Llamatik 2.1.0 AAR jni/ directories containing libwhisper.so.
internal fun isWhisperSupported(abis: Array<out String>): Boolean = abis.any { it in whisperAbis }

private val whisperAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

internal actual fun isNativeLoadFailure(error: Throwable): Boolean = error is LinkageError

internal actual val whisperFileSystem: FileSystem get() = FileSystem.SYSTEM
