package com.gucodero.kore.speech.whisper

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem

/** Crea el backend Whisper local para Android. */
public object KoreSpeechWhisper {
    /** Crea un reconocedor con el contexto de aplicación y la configuración de caché indicada. */
    public fun recognizer(context: Context, config: WhisperConfig = WhisperConfig()): WhisperSpeechRecognizer {
        val app = context.applicationContext
        return WhisperSpeechRecognizer(
            engine = WhisperRuntime.engine(config, smallModel, app.cacheDir.resolve("kore-speech/whisper").path),
            microphone = AndroidPcmMicrophone(app),
            prompt = config.prompt,
            permissionGranted = { hasMicrophonePermission(app) },
        )
    }
}

internal actual fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp, configure)
internal actual fun isWhisperSupported(): Boolean = true
internal actual fun isNativeLoadFailure(error: Throwable): Boolean = error is LinkageError

internal actual val whisperFileSystem: FileSystem get() = FileSystem.SYSTEM
