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
    private val model =
        WhisperModel(
            url = "https://example.invalid/model.bin",
            sizeBytes = payload.size.toLong(),
            sha256 = payload.sha256().hex(),
        )

    @AfterTest
    fun cleanUp() {
        files.deleteRecursively(fileOrDirectory = directory)
    }

    @Test
    fun givenVerifiedCache_whenPreparingAgain_thenReusesWithoutDownloading() = runTest {
        var downloads = 0
        val store = WhisperModelStore(
            model = model,
            directory = directory,
            newClient = {
                HttpClient(
                    engine = MockEngine {
                        downloads++
                        respond(content = payload.toByteArray())
                    },
                )
            },
        )
        val progress = mutableListOf<Float?>()
        store.prepare { progress.add(element = it) }
        store.prepare {}

        assertEquals(
            expected = 1,
            actual = downloads,
        )
        assertEquals(
            expected = 0f,
            actual = progress.first(),
        )
        assertEquals(
            expected = 1f,
            actual = progress.last(),
        )
        assertEquals(
            expected = payload,
            actual = files.read(file = store.modelPath) { readByteString() },
        )
    }

    @Test
    fun givenCorruptedCacheOfSameSize_whenPreparing_thenReplacesIt() = runTest {
        val store = WhisperModelStore(
            model = model,
            directory = directory,
            newClient = {
                HttpClient(engine = MockEngine { respond(content = payload.toByteArray()) })
            },
        )
        files.write(file = store.modelPath) { write(source = ByteArray(size = payload.size)) }
        store.prepare {}
        assertEquals(
            expected = payload,
            actual = files.read(file = store.modelPath) { readByteString() },
        )
    }

    @Test
    fun givenTruncatedResponse_whenRetried_thenInstallsOnlyTheVerifiedModel() = runTest {
        var downloads = 0
        val store = WhisperModelStore(
            model = model,
            directory = directory,
            newClient = {
                HttpClient(
                    engine = MockEngine {
                        downloads++
                        respond(
                            content = if (downloads ==
                                1
                            ) {
                                payload
                                    .substring(
                                        beginIndex = 0,
                                        endIndex = 4,
                                    ).toByteArray()
                            } else {
                                payload.toByteArray()
                            },
                        )
                    },
                )
            },
        )
        assertFailsWith<ModelDownloadException> { store.prepare {} }
        assertTrue(actual = files.list(dir = directory).isEmpty())
        store.prepare {}
        assertEquals(
            expected = listOf(element = store.modelPath),
            actual = files.list(dir = directory),
        )
    }

    @Test
    fun givenDownloadInProgress_whenCancelled_thenDiscardsPartialAndCanRetry() = runTest {
        val streaming = ByteChannel()
        val progress = CompletableDeferred<Unit>()
        var downloads = 0
        val store = WhisperModelStore(
            model = model,
            directory = directory,
            newClient = {
                HttpClient(
                    engine = MockEngine {
                        downloads++
                        if (downloads == 1) respond(content = streaming) else respond(content = payload.toByteArray())
                    },
                )
            },
        )
        val download = launch {
            store.prepare {
                if (it != null && it > 0) {
                    progress.complete(value = Unit)
                }
            }
        }
        streaming.writeFully(
            value = payload
                .substring(
                    beginIndex = 0,
                    endIndex = 4,
                ).toByteArray(),
        )
        streaming.flush()
        progress.await()
        assertFalse(actual = files.exists(path = store.modelPath))
        download.cancelAndJoin()
        streaming.cancel(cause = null)
        assertTrue(actual = files.list(dir = directory).isEmpty())

        store.prepare {}
        assertEquals(
            expected = payload,
            actual = files.read(file = store.modelPath) { readByteString() },
        )
    }
}
