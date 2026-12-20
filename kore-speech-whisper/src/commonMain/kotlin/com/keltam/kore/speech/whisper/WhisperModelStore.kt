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

/** Installs a verified model with an atomic move within the cache. */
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
            if (isValid(path = modelPath)) {
                return
            }
            val parent = checkNotNull(value = modelPath.parent)
            files.createDirectories(dir = parent)
            val partial = parent / "${modelPath.name}.${Random.nextLong().toULong()}.part"
            try {
                onProgress(0f)
                download(
                    partial = partial,
                    onProgress = onProgress,
                )
                if (!isValid(path = partial)) {
                    throw ModelDownloadException(message = "Model size or SHA-256 mismatch")
                }
                context.ensureActive()
                files.atomicMove(
                    source = partial,
                    target = modelPath,
                )
                onProgress(1f)
            } finally {
                try {
                    files.delete(path = partial)
                } catch (_: IOException) {
                    // Leftover temporary files never count as installed models.
                }
            }
        } catch (error: IOException) {
            context.ensureActive()
            throw ModelDownloadException(
                message = "Could not save or verify the Whisper model",
                cause = error,
            )
        }
    }

    private suspend fun isValid(path: Path): Boolean {
        if (files.metadataOrNull(path = path)?.size != model.sizeBytes) {
            return false
        }
        val context = currentCoroutineContext()
        val hash = HashingSource.sha256(source = files.source(file = path))
        hash.buffer().use { source ->
            val buffer = ByteArray(size = BUFFER_SIZE)
            while (source.read(sink = buffer) != -1) context.ensureActive()
            return hash.hash.hex().equals(
                other = model.sha256,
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
            client.prepareGet(urlString = model.url).execute { response ->
                receivedResponse = true
                if (!response.status.isSuccess()) {
                    throw ModelDownloadException(message = "Model download returned HTTP ${response.status.value}")
                }
                val channel = response.bodyAsChannel()
                val context = currentCoroutineContext()
                val buffer = ByteArray(size = BUFFER_SIZE)
                var copied = 0L
                var reported = 0
                files
                    .sink(
                        file = partial,
                        mustCreate = true,
                    ).buffer()
                    .use { sink ->
                        while (true) {
                            context.ensureActive()
                            val read = channel.readAvailable(
                                buffer = buffer,
                                offset = 0,
                                length = buffer.size,
                            )
                            if (read < 0) {
                                break
                            }
                            if (read == 0) {
                                continue
                            }
                            if (read.toLong() > model.sizeBytes - copied) {
                                throw ModelDownloadException(message = "Download exceeds expected model size")
                            }
                            sink.write(
                                source = buffer,
                                offset = 0,
                                byteCount = read,
                            )
                            copied += read
                            val percent = (100.0 * copied / model.sizeBytes).toInt().coerceAtMost(maximumValue = 99)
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
                throw ModelNetworkException(cause = error)
            }
            throw ModelDownloadException(
                message = "Could not complete the model download",
                cause = error,
            )
        } finally {
            client.close()
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
