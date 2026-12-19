package com.keltam.kore.speech.whisper

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import okio.FileSystem
import okio.Path.Companion.toPath

/** La preparación vive en el ámbito de la app y sobrevive a una colección de dictado. */
internal object WhisperRuntime {
    private val scope = CoroutineScope(context = SupervisorJob() + Dispatchers.IO)

    fun engine(
        config: WhisperConfig,
        defaultModel: WhisperModel,
        defaultDirectory: String,
    ): WhisperEngine {
        val store = WhisperModelStore(
            model = config.model ?: defaultModel,
            directory = (config.cacheDirectory ?: defaultDirectory).toPath(normalize = true),
            newClient = {
                newWhisperHttpClient {
                    install(plugin = HttpTimeout) {
                        connectTimeoutMillis = 15_000
                        socketTimeoutMillis = 30_000
                    }
                }
            },
        )
        return LlamatikWhisperEngine(
            store = store,
            scope = scope,
            isSupported = isWhisperSupported(),
        )
    }
}

internal expect fun newWhisperHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient

internal expect fun isWhisperSupported(): Boolean

internal expect fun isNativeLoadFailure(error: Throwable): Boolean

internal expect val whisperFileSystem: FileSystem
