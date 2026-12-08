package com.gucodero.kore.speech

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

internal expect val webSpeechBridge: WebSpeechBridge

internal actual fun platformSpeechRecognizer(): SpeechRecognizer = browserRecognizer

private val browserRecognizer by lazy { WebSpeechRecognizer(webSpeechBridge) }

internal interface WebSpeechBridge {
    val isSecureContext: Boolean
    val isSupported: Boolean
    suspend fun hasMicrophone(): Boolean?
    fun observeDevices(onChange: () -> Unit): () -> Unit
    fun create(languageTag: String, events: WebSpeechEvents): WebSpeechHandle
}

internal interface WebSpeechHandle {
    fun start()
    fun stop()
    fun dispose()
}

internal interface WebSpeechEvents {
    fun started()
    fun speechEnded()
    fun result(parts: List<WebSpeechPart>)
    fun error(code: String)
    fun ended()
}

internal data class WebSpeechPart(val text: String, val isFinal: Boolean)

internal class WebSpeechRecognizer(private val bridge: WebSpeechBridge) : SpeechRecognizer {
    private var microphonePresent: Boolean? = null
    private var deviceProbe = 0
    private var active: ListeningSession? = null

    private val browserUnavailable: SpeechUnavailableReason?
        get() = when {
            !bridge.isSecureContext -> SpeechUnavailableReason.InsecureContext
            !bridge.isSupported -> SpeechUnavailableReason.BrowserNotSupported
            else -> null
        }

    override val endsWithUtterance: Boolean = true

    override val availability: SpeechAvailability
        get() {
            val reason = browserUnavailable
                ?: SpeechUnavailableReason.NoMicrophone.takeIf { microphonePresent == false }
            return if (reason == null) SpeechAvailability.Available else SpeechAvailability.Unavailable(reason)
        }

    override suspend fun checkAvailability(): SpeechAvailability {
        if (browserUnavailable == null) {
            val probe = ++deviceProbe
            val present = withTimeoutOrNull(1_000) { bridge.hasMicrophone() }
            if (probe == deviceProbe) microphonePresent = present
        }
        return availability
    }

    override val availabilityChanges: Flow<SpeechAvailability> = callbackFlow {
        val unsubscribe = if (browserUnavailable == null) {
            bridge.observeDevices { trySend(Unit) }
        } else {
            {}
        }
        trySend(Unit)
        awaitClose(unsubscribe)
    }.conflate().map { checkAvailability() }.distinctUntilChanged()

    override fun listen(languageTag: String): Flow<SpeechEvent> {
        requireLanguageTag(languageTag)
        return callbackFlow<SpeechEvent> {
            active?.session?.cancel()
            val availability = this@WebSpeechRecognizer.availability
            if (availability is SpeechAvailability.Unavailable) {
                trySend(SpeechEvent.Failure(SpeechError.Unavailable(availability.reason)))
                close()
                return@callbackFlow
            }

            val current = ListeningSession(emit = { trySend(it) }, close = { close() })
            active = current
            try {
                val handle = bridge.create(languageTag, current)
                current.handle = handle
                handle.start()
                awaitClose()
            } finally {
                current.session.cancel()
            }
        }.buffer(Channel.UNLIMITED)
    }

    override fun stop() {
        active?.stop()
    }

    private inner class ListeningSession(emit: (SpeechEvent) -> Unit, close: () -> Unit) : WebSpeechEvents {
        var handle: WebSpeechHandle? = null
        private var started = false
        private var stopping = false
        val session = SpeechSession(emit) {
            if (active === this) active = null
            try {
                handle?.dispose()
            } finally {
                close()
            }
        }

        fun stop() {
            if (stopping) return
            stopping = true
            handle?.stop()
        }

        override fun started() {
            if (started) return
            started = true
            session.ready()
        }

        override fun speechEnded() = session.speechEnded()

        override fun result(parts: List<WebSpeechPart>) {
            if (parts.isEmpty()) return
            val text = joinSpeechParts(parts.map { it.text })
            if (parts.all { it.isFinal }) session.final(text) else session.partial(text)
        }

        override fun error(code: String) = session.fail(webSpeechError(code), recoverPartial = false)

        override fun ended() = session.end()
    }
}

private fun webSpeechError(code: String): SpeechError = when (code) {
    "not-allowed", "NotAllowedError", "SecurityError" -> SpeechError.PermissionDenied
    "service-not-allowed" -> SpeechError.ServiceNotAllowed
    "audio-capture", "NotFoundError" -> SpeechError.Unavailable(SpeechUnavailableReason.NoMicrophone)
    "no-speech" -> SpeechError.NoSpeech
    "language-not-supported" -> SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported)
    "network" -> SpeechError.Failed(IllegalStateException("Falló el servicio de reconocimiento del navegador (network)"))
    else -> SpeechError.Failed(IllegalStateException("Falló el reconocimiento del navegador ($code)"))
}
