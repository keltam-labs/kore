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
        assertTrue(recognizer.endsWithUtterance)
        // Las consultas del navegador resuelven promesas con el reloj real.
        assertEquals(
            SpeechAvailability.Available,
            withContext(Dispatchers.Default) {
                recognizer.availabilityChanges.first()
            },
        )
        assertEquals(0, browser.deviceListeners())

        val events = mutableListOf<SpeechEvent>()
        val listening = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        assertEquals(1, browser.starts())
        assertEquals("es-PE,true,false,1", browser.configuration())

        browser.result("Hol", false)
        recognizer.stop()
        recognizer.stop()
        assertEquals(1, browser.stops())
        assertEquals(0, browser.aborts())

        browser.result("Hola.", true)
        listening.join()
        assertEquals(listOf(SpeechEvent.Listening, SpeechEvent.Partial("Hol"), SpeechEvent.Final("Hola.")), events)
        assertEquals(1, browser.aborts())
        assertFalse(browser.hasHandlers())

        val cancelled = launch { recognizer.listen("en-GB").toList() }
        runCurrent()
        assertTrue(browser.hasHandlers())
        cancelled.cancelAndJoin()
        assertEquals(2, browser.aborts())
        assertFalse(browser.hasHandlers())

        val errors = mutableListOf<SpeechEvent>()
        val failed = launch { recognizer.listen("en-GB").toList(errors) }
        runCurrent()
        browser.error("service-not-allowed")
        failed.join()
        assertEquals(listOf(SpeechEvent.Listening, SpeechEvent.Failure(SpeechError.ServiceNotAllowed)), errors)
        assertEquals(3, browser.aborts())
        assertFalse(browser.hasHandlers())
    } finally {
        browser.restore()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun testBrowserMicrophone(install: () -> BrowserSpeechFixture) = runTest {
    val browser = install()
    try {
        val recognizer = KoreSpeech.recognizer()
        val absent = SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)

        suspend fun availability() = withContext(Dispatchers.Default) { recognizer.checkAvailability() }

        browser.configure("", "", "granted")
        assertEquals(absent, availability())
        assertEquals(
            listOf(SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.NoMicrophone))),
            withContext(Dispatchers.Default) { recognizer.listen("es-PE").toList() },
        )
        assertEquals(0, browser.starts())

        browser.configure("", "", "prompt")
        assertEquals(SpeechAvailability.Available, availability())
        val listening = launch { recognizer.listen("es-PE").toList() }
        runCurrent()
        assertEquals(1, browser.starts())
        listening.cancelAndJoin()

        browser.configure("audiooutput", "Altavoces", "unsupported")
        assertEquals(absent, availability())
        browser.configure("", "", "unsupported")
        assertEquals(SpeechAvailability.Available, availability())
        browser.configure("audioinput", "", "denied")
        assertEquals(SpeechAvailability.Available, availability())
    } finally {
        browser.restore()
    }
}
