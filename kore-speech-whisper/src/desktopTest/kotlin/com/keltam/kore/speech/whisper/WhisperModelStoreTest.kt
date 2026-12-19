package com.keltam.kore.speech.whisper

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WhisperModelStoreTest {
    private val payload = "lmgg-modelo".encodeUtf8()
    private val directory = Files.createTempDirectory("kore-whisper-test").toOkioPath()
    private val files = FileSystem.SYSTEM
    private val model = WhisperModel("https://example.invalid/model.bin", payload.size.toLong(), payload.sha256().hex())

    @AfterTest
    fun cleanUp() {
        files.deleteRecursively(directory)
    }

    @Test
    fun givenVerifiedCache_whenPreparingAgain_thenReusesWithoutDownloading() = runTest {
        var downloads = 0
        val store = WhisperModelStore(model, directory, {
            HttpClient(
                MockEngine {
                    downloads++
                    respond(payload.toByteArray())
                },
            )
        })
        val progress = mutableListOf<Float?>()
        store.prepare { progress.add(it) }
        store.prepare {}

        assertEquals(1, downloads)
        assertEquals(0f, progress.first())
        assertEquals(1f, progress.last())
        assertEquals(payload, files.read(store.modelPath) { readByteString() })
    }

    @Test
    fun givenCorruptedCacheOfSameSize_whenPreparing_thenReplacesIt() = runTest {
        val store = WhisperModelStore(model, directory, {
            HttpClient(MockEngine { respond(payload.toByteArray()) })
        })
        files.write(store.modelPath) { write(ByteArray(payload.size)) }
        store.prepare {}
        assertEquals(payload, files.read(store.modelPath) { readByteString() })
    }

    @Test
    fun givenTruncatedResponse_whenRetried_thenInstallsOnlyTheVerifiedModel() = runTest {
        var downloads = 0
        val store = WhisperModelStore(model, directory, {
            HttpClient(
                MockEngine {
                    downloads++
                    respond(if (downloads == 1) payload.substring(0, 4).toByteArray() else payload.toByteArray())
                },
            )
        })
        assertFailsWith<ModelDownloadException> { store.prepare {} }
        assertTrue(files.list(directory).isEmpty())
        store.prepare {}
        assertEquals(listOf(store.modelPath), files.list(directory))
    }

    @Test
    fun givenDownloadInProgress_whenCancelled_thenDiscardsPartialAndCanRetry() = runTest {
        val streaming = ByteChannel()
        val progress = CompletableDeferred<Unit>()
        var downloads = 0
        val store = WhisperModelStore(model, directory, {
            HttpClient(
                MockEngine {
                    downloads++
                    if (downloads == 1) respond(streaming) else respond(payload.toByteArray())
                },
            )
        })
        val download = launch {
            store.prepare {
                if (it != null && it > 0) {
                    progress.complete(Unit)
                }
            }
        }
        streaming.writeFully(payload.substring(0, 4).toByteArray())
        streaming.flush()
        progress.await()
        assertFalse(files.exists(store.modelPath))
        download.cancelAndJoin()
        streaming.cancel(null)
        assertTrue(files.list(directory).isEmpty())

        store.prepare {}
        assertEquals(payload, files.read(store.modelPath) { readByteString() })
    }
}
