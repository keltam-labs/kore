package com.keltam.kore.speech

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class BrowserSpeechFixture(
    val configure: (kind: String, label: String, permission: String) -> Unit,
    val result: (text: String, isFinal: Boolean) -> Unit,
    val error: (String) -> Unit,
    val configuration: () -> String,
    val starts: () -> Int,
    val stops: () -> Int,
    val aborts: () -> Int,
    val hasHandlers: () -> Boolean,
    val deviceListeners: () -> Int,
    val restore: () -> Unit,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun testBrowserRecognition(install: () -> BrowserSpeechFixture) = runTest {
    val browser = install()
    try {
        browser.configure("audioinput", "", "prompt")
        val recognizer = KoreSpeech.recognizer()
        assertTrue(actual = recognizer.endsWithUtterance)
        // Las consultas del navegador resuelven promesas con el reloj real.
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = withContext(context = Dispatchers.Default) {
                recognizer.availabilityChanges.first()
            },
        )
        assertEquals(
            expected = 0,
            actual = browser.deviceListeners(),
        )

        val events = mutableListOf<SpeechEvent>()
        val listening = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        assertEquals(
            expected = 1,
            actual = browser.starts(),
        )
        assertEquals(
            expected = "es-PE,true,false,1",
            actual = browser.configuration(),
        )

        browser.result("Hol", false)
        recognizer.stop()
        recognizer.stop()
        assertEquals(
            expected = 1,
            actual = browser.stops(),
        )
        assertEquals(
            expected = 0,
            actual = browser.aborts(),
        )

        browser.result("Hola.", true)
        listening.join()
        assertEquals(
            expected = listOf(
                SpeechEvent.Listening,
                SpeechEvent.Partial(
                    text = "Hol",
                ),
                SpeechEvent.Final(text = "Hola."),
            ),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = browser.aborts(),
        )
        assertFalse(actual = browser.hasHandlers())

        val cancelled = launch { recognizer.listen(languageTag = "en-GB").toList() }
        runCurrent()
        assertTrue(actual = browser.hasHandlers())
        cancelled.cancelAndJoin()
        assertEquals(
            expected = 2,
            actual = browser.aborts(),
        )
        assertFalse(actual = browser.hasHandlers())

        val errors = mutableListOf<SpeechEvent>()
        val failed = launch { recognizer.listen(languageTag = "en-GB").toList(destination = errors) }
        runCurrent()
        browser.error("service-not-allowed")
        failed.join()
        assertEquals(
            expected = listOf(SpeechEvent.Listening, SpeechEvent.Failure(error = SpeechError.ServiceNotAllowed)),
            actual = errors,
        )
        assertEquals(
            expected = 3,
            actual = browser.aborts(),
        )
        assertFalse(actual = browser.hasHandlers())
    } finally {
        browser.restore()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun testBrowserMicrophone(install: () -> BrowserSpeechFixture) = runTest {
    val browser = install()
    try {
        val recognizer = KoreSpeech.recognizer()
        val absent = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)

        suspend fun availability() = withContext(context = Dispatchers.Default) { recognizer.checkAvailability() }

        browser.configure("", "", "granted")
        assertEquals(
            expected = absent,
            actual = availability(),
        )
        assertEquals(
            expected = listOf(
                element = SpeechEvent.Failure(
                    error = SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
                ),
            ),
            actual = withContext(context = Dispatchers.Default) { recognizer.listen(languageTag = "es-PE").toList() },
        )
        assertEquals(
            expected = 0,
            actual = browser.starts(),
        )

        browser.configure("", "", "prompt")
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = availability(),
        )
        val listening = launch { recognizer.listen(languageTag = "es-PE").toList() }
        runCurrent()
        assertEquals(
            expected = 1,
            actual = browser.starts(),
        )
        listening.cancelAndJoin()

        browser.configure("audiooutput", "Altavoces", "unsupported")
        assertEquals(
            expected = absent,
            actual = availability(),
        )
        browser.configure("", "", "unsupported")
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = availability(),
        )
        browser.configure("audioinput", "", "denied")
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = availability(),
        )
    } finally {
        browser.restore()
    }
}
