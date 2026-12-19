package com.keltam.kore.speech.whisper

import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.HashingSource
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import kotlin.random.Random

/** Instala un modelo verificado mediante un movimiento atómico dentro de la caché. */
internal class WhisperModelStore(
    private val model: WhisperModel,
    directory: Path,
    private val newClient: () -> HttpClient,
    val files: FileSystem = whisperFileSystem,
) {
    val modelPath: Path = directory / "${model.sha256.lowercase()}.bin"
    val temporaryDirectory: Path = directory / "audio"

    suspend fun prepare(onProgress: (Float?) -> Unit) {
        val context = currentCoroutineContext()
        try {
            if (isValid(modelPath)) {
                return
            }
            val parent = checkNotNull(modelPath.parent)
            files.createDirectories(parent)
            val partial = parent / "${modelPath.name}.${Random.nextLong().toULong()}.part"
            try {
                onProgress(0f)
                download(partial, onProgress)
                if (!isValid(partial)) {
                    throw ModelDownloadException("El modelo no coincide con su tamaño o SHA-256")
                }
                context.ensureActive()
                files.atomicMove(partial, modelPath)
                onProgress(1f)
            } finally {
                try {
                    files.delete(partial)
                } catch (_: IOException) {
                    // Un temporal residual no se toma como un modelo instalado.
                }
            }
        } catch (error: IOException) {
            context.ensureActive()
            throw ModelDownloadException("No se pudo guardar o verificar el modelo de Whisper", error)
        }
    }

    private suspend fun isValid(path: Path): Boolean {
        if (files.metadataOrNull(path)?.size != model.sizeBytes) {
            return false
        }
        val context = currentCoroutineContext()
        val hash = HashingSource.sha256(files.source(path))
        hash.buffer().use { source ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (source.read(buffer) != -1) context.ensureActive()
            return hash.hash.hex().equals(
                model.sha256,
                ignoreCase = true,
            )
        }
    }

    private suspend fun download(
        partial: Path,
        onProgress: (Float?) -> Unit,
    ) {
        val client = newClient()
        var receivedResponse = false
        try {
            client.prepareGet(model.url).execute { response ->
                receivedResponse = true
                if (!response.status.isSuccess()) {
                    throw ModelDownloadException("La descarga del modelo respondió HTTP ${response.status.value}")
                }
                val channel = response.bodyAsChannel()
                val context = currentCoroutineContext()
                val buffer = ByteArray(BUFFER_SIZE)
                var copied = 0L
                var reported = 0
                files
                    .sink(
                        partial,
                        mustCreate = true,
                    ).buffer()
                    .use { sink ->
                        while (true) {
                            context.ensureActive()
                            val read = channel.readAvailable(buffer, 0, buffer.size)
                            if (read < 0) {
                                break
                            }
                            if (read == 0) {
                                continue
                            }
                            if (read.toLong() > model.sizeBytes - copied) {
                                throw ModelDownloadException("La descarga supera el tamaño esperado del modelo")
                            }
                            sink.write(buffer, 0, read)
                            copied += read
                            val percent = (100.0 * copied / model.sizeBytes).toInt().coerceAtMost(99)
                            if (percent != reported) {
                                reported = percent
                                onProgress(percent / 100f)
                            }
                        }
                    }
            }
        } catch (error: ModelDownloadException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!receivedResponse) {
                throw ModelNetworkException(error)
            }
            throw ModelDownloadException("No se pudo completar la descarga del modelo", error)
        } finally {
            client.close()
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
