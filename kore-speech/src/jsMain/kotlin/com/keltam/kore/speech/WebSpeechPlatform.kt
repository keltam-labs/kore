@file:Suppress("UNUSED_PARAMETER")

package com.keltam.kore.speech

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal actual val webSpeechBridge: WebSpeechBridge = object : WebSpeechBridge {
    override val isSecureContext: Boolean get() = browserIsSecure()
    override val isSupported: Boolean get() = browserIsSupported()

    override suspend fun hasMicrophone(): Boolean? = suspendCancellableCoroutine { continuation ->
        probeMicrophone { status ->
            if (continuation.isActive) {
                continuation.resume(value = status.takeIf { it >= 0 }?.let { it == 1 })
            }
        }
    }

    override fun observeDevices(onChange: () -> Unit): () -> Unit {
        val subscription = observeBrowserDevices(changed = onChange)
        return { subscription.dispose() }
    }

    override fun create(
        languageTag: String,
        events: WebSpeechEvents,
    ): WebSpeechHandle {
        val handle = createBrowserHandle(
            languageTag = languageTag,
            started = events::started,
            speechEnded = events::speechEnded,
            result = { results ->
                events.result(
                    parts = List(size = results.length) { index ->
                        val part = browserPart(
                            results = results,
                            index = index,
                        )
                        WebSpeechPart(
                            text = bestTranscript(part = part),
                            isFinal = part.isFinal,
                        )
                    },
                )
            },
            failed = events::error,
            ended = events::ended,
        )
        return object : WebSpeechHandle {
            override fun start() = handle.start()

            override fun stop() = handle.stop()

            override fun dispose() = handle.dispose()
        }
    }
}

private external interface BrowserHandle {
    fun start()

    fun stop()

    fun dispose()
}

private external interface BrowserSubscription {
    fun dispose()
}

private external interface BrowserResults {
    val length: Int
}

private external interface BrowserPart {
    val isFinal: Boolean
}

private fun browserIsSecure(): Boolean = js(
    code = """typeof window === 'undefined' || window.isSecureContext === true""",
)

private fun browserIsSupported(): Boolean = js(
    code = """typeof window !== 'undefined' &&
        (typeof window.SpeechRecognition === 'function' || typeof window.webkitSpeechRecognition === 'function')""",
)

// js() no ve los parámetros de Kotlin por nombre (el compilador los renombra): cada puente devuelve la función JS
// y Kotlin la llama con sus argumentos.
private fun probeMicrophone(done: (Int) -> Unit) {
    probeMicrophoneJs(done)
}

private val probeMicrophoneJs: dynamic =
    js(
        code = """(function (done) {
        Promise.resolve().then(function () {
            return navigator.mediaDevices.enumerateDevices();
        }).then(function (list) {
            if (list.some(function (device) { return device.kind === 'audioinput'; })) return 1;
            if (list.some(function (device) { return !!device.label; })) return 0;
            return navigator.permissions.query({ name: 'microphone' }).then(function (permission) {
                return permission.state === 'granted' ? 0 : -1;
            });
        }).then(done, function () { done(-1); });
    })""",
    )

private fun observeBrowserDevices(changed: () -> Unit): BrowserSubscription =
    observeBrowserDevicesJs(changed).unsafeCast<BrowserSubscription>()

private val observeBrowserDevicesJs: dynamic =
    js(
        code = """(function (changed) {
        var devices = typeof navigator === 'undefined' ? null : navigator.mediaDevices;
        if (devices) devices.addEventListener('devicechange', changed);
        return { dispose: function () { if (devices) devices.removeEventListener('devicechange', changed); } };
    })""",
    )

private fun createBrowserHandle(
    languageTag: String,
    started: () -> Unit,
    speechEnded: () -> Unit,
    result: (BrowserResults) -> Unit,
    failed: (String) -> Unit,
    ended: () -> Unit,
): BrowserHandle =
    createBrowserHandleJs(languageTag, started, speechEnded, result, failed, ended).unsafeCast<BrowserHandle>()

private val createBrowserHandleJs: dynamic =
    js(
        code = """(function (languageTag, started, speechEnded, result, failed, ended) {
        var recognition;
        return {
            start: function () {
                try {
                    var Constructor = typeof window.SpeechRecognition === 'function'
                        ? window.SpeechRecognition : window.webkitSpeechRecognition;
                    recognition = new Constructor();
                    recognition.lang = languageTag;
                    recognition.interimResults = true;
                    recognition.continuous = false;
                    recognition.maxAlternatives = 1;
                    recognition.onstart = recognition.onaudiostart = function () { started(); };
                    recognition.onspeechend = function () { speechEnded(); };
                    recognition.onresult = function (event) { result(event.results); };
                    recognition.onerror = function (event) { failed(event.error || 'unknown'); };
                    recognition.onend = function () { ended(); };
                    recognition.start();
                } catch (error) {
                    failed(error.name || 'start');
                }
            },
            stop: function () {
                try { recognition.stop(); }
                catch (error) { if (error.name !== 'InvalidStateError') failed(error.name || 'stop'); }
            },
            dispose: function () {
                if (!recognition) return;
                recognition.onstart = recognition.onaudiostart = recognition.onspeechend = null;
                recognition.onresult = recognition.onerror = recognition.onend = null;
                try { recognition.abort(); } catch (_) {}
            }
        };
    })""",
    )

private fun browserPart(
    results: BrowserResults,
    index: Int,
): BrowserPart = results.asDynamic()[index].unsafeCast<BrowserPart>()

private fun bestTranscript(part: BrowserPart): String = (part.asDynamic()[0]?.transcript as? String) ?: ""
