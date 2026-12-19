@file:OptIn(ExperimentalWasmJsInterop::class)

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

private external interface BrowserHandle : JsAny {
    fun start()

    fun stop()

    fun dispose()
}

private external interface BrowserSubscription : JsAny {
    fun dispose()
}

private external interface BrowserResults : JsAny {
    val length: Int
}

private external interface BrowserPart : JsAny {
    val isFinal: Boolean
}

@JsFun(code = """() => typeof window === 'undefined' || window.isSecureContext === true""")
private external fun browserIsSecure(): Boolean

@JsFun(
    code = """() => typeof window !== 'undefined' &&
        (typeof window.SpeechRecognition === 'function' || typeof window.webkitSpeechRecognition === 'function')""",
)
private external fun browserIsSupported(): Boolean

@JsFun(
    code = """(done) => {
        Promise.resolve().then(function () {
            return navigator.mediaDevices.enumerateDevices();
        }).then(function (list) {
            if (list.some(function (device) { return device.kind === 'audioinput'; })) return 1;
            if (list.some(function (device) { return !!device.label; })) return 0;
            return navigator.permissions.query({ name: 'microphone' }).then(function (permission) {
                return permission.state === 'granted' ? 0 : -1;
            });
        }).then(done, function () { done(-1); });
    }""",
)
private external fun probeMicrophone(done: (Int) -> Unit): Unit

@JsFun(
    code = """(changed) => {
        const devices = typeof navigator === 'undefined' ? null : navigator.mediaDevices;
        if (devices) devices.addEventListener('devicechange', changed);
        return { dispose() { if (devices) devices.removeEventListener('devicechange', changed); } };
    }""",
)
private external fun observeBrowserDevices(changed: () -> Unit): BrowserSubscription

@JsFun(
    code = """(languageTag, started, speechEnded, result, failed, ended) => {
        let recognition;
        return {
            start() {
                try {
                    const Constructor = typeof window.SpeechRecognition === 'function'
                        ? window.SpeechRecognition : window.webkitSpeechRecognition;
                    recognition = new Constructor();
                    recognition.lang = languageTag;
                    recognition.interimResults = true;
                    recognition.continuous = false;
                    recognition.maxAlternatives = 1;
                    recognition.onstart = recognition.onaudiostart = () => started();
                    recognition.onspeechend = () => speechEnded();
                    recognition.onresult = event => result(event.results);
                    recognition.onerror = event => failed(event.error || 'unknown');
                    recognition.onend = () => ended();
                    recognition.start();
                } catch (error) {
                    failed(error.name || 'start');
                }
            },
            stop() {
                try { recognition.stop(); }
                catch (error) { if (error.name !== 'InvalidStateError') failed(error.name || 'stop'); }
            },
            dispose() {
                if (!recognition) return;
                recognition.onstart = recognition.onaudiostart = recognition.onspeechend = null;
                recognition.onresult = recognition.onerror = recognition.onend = null;
                try { recognition.abort(); } catch (_) {}
            }
        };
    }""",
)
private external fun createBrowserHandle(
    languageTag: String,
    started: () -> Unit,
    speechEnded: () -> Unit,
    result: (BrowserResults) -> Unit,
    failed: (String) -> Unit,
    ended: () -> Unit,
): BrowserHandle

@JsFun(code = """(results, index) => results[index]""")
private external fun browserPart(
    results: BrowserResults,
    index: Int,
): BrowserPart

@JsFun(code = """(part) => part[0] ? part[0].transcript : ''""")
private external fun bestTranscript(part: BrowserPart): String
