package com.keltam.kore.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal expect val webSpeechBridge: WebSpeechBridge

internal actual fun platformSpeechRecognizer(): SpeechRecognizer = browserRecognizer

internal actual fun platformWakeWordUnavailableReason(): SpeechUnavailableReason =
    SpeechUnavailableReason.PlatformNotSupported

private val browserRecognizer by lazy { WebSpeechRecognizer(bridge = webSpeechBridge) }

internal interface WebSpeechBridge {
    val isSecureContext: Boolean
    val isSupported: Boolean

    suspend fun hasMicrophone(): Boolean?

    fun observeDevices(onChange: () -> Unit): () -> Unit

    fun create(
        languageTag: String,
        events: WebSpeechEvents,
    ): WebSpeechHandle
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

internal data class WebSpeechPart(
    val text: String,
    val isFinal: Boolean,
)

/**
 * Si el navegador termina tras emitir solo parciales, no hay un [SpeechEvent.Final]:
 * el modo voz descarta la frase y el dictado conserva el parcial en el borrador.
 */
internal class WebSpeechRecognizer(
    private val bridge: WebSpeechBridge,
    private val startupTimeout: Duration = 8.seconds,
) : SpeechRecognizer {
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
            return if (reason == null) SpeechAvailability.Available else SpeechAvailability.Unavailable(reason = reason)
        }

    override suspend fun checkAvailability(): SpeechAvailability {
        if (browserUnavailable == null) {
            val probe = ++deviceProbe
            // Un sondeo sin respuesta conserva lo que se sabía; uno inconcluso (el navegador aún no lo sabe) lo borra.
            val probed = withTimeoutOrNull(timeMillis = 1_000) { Probed(present = bridge.hasMicrophone()) }
            if (probe == deviceProbe && probed != null) {
                microphonePresent = probed.present
            }
        }
        return availability
    }

    override val availabilityChanges: Flow<SpeechAvailability> = callbackFlow {
        val unsubscribe = if (browserUnavailable == null) {
            bridge.observeDevices { trySend(element = Unit) }
        } else {
            {}
        }
        trySend(element = Unit)
        awaitClose(block = unsubscribe)
    }.conflate().map { checkAvailability() }.distinctUntilChanged()

    override fun listen(languageTag: String): Flow<SpeechEvent> {
        requireLanguageTag(languageTag = languageTag)
        return callbackFlow<SpeechEvent> {
            val availability = if (microphonePresent ==
                false
            ) {
                checkAvailability()
            } else {
                this@WebSpeechRecognizer.availability
            }
            if (availability is SpeechAvailability.Unavailable) {
                trySend(element = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = availability.reason)))
                close()
                return@callbackFlow
            }

            active?.session?.fail(error = SpeechError.Replaced)
            val current = ListeningSession(
                emit = { trySend(element = it) },
                close = { close() },
            )
            active = current
            try {
                val handle = bridge.create(
                    languageTag = languageTag,
                    events = current,
                )
                current.handle = handle
                handle.start()
                withTimeoutOrNull(timeout = startupTimeout) { current.firstCallback.await() }
                if (!current.firstCallback.isCompleted) {
                    current.session.fail(error = SpeechError.Unavailable(reason = SpeechUnavailableReason.NoRecognizer))
                }
                awaitClose()
            } finally {
                current.session.cancel()
            }
        }.buffer(capacity = Channel.UNLIMITED)
    }

    override fun stop() {
        active?.stop()
    }

    private inner class ListeningSession(
        emit: (SpeechEvent) -> Unit,
        close: () -> Unit,
    ) : WebSpeechEvents {
        var handle: WebSpeechHandle? = null
        val firstCallback = CompletableDeferred<Unit>()
        private var started = false
        private var stopping = false
        val session = SpeechSession(emit = emit) {
            if (active === this) {
                active = null
            }
            try {
                handle?.dispose()
            } finally {
                close()
            }
        }

        fun stop() {
            if (stopping) {
                return
            }
            stopping = true
            handle?.stop()
        }

        override fun started() {
            firstCallback.complete(value = Unit)
            if (started) {
                return
            }
            started = true
            session.ready()
        }

        override fun speechEnded() {
            firstCallback.complete(value = Unit)
            session.speechEnded()
        }

        override fun result(parts: List<WebSpeechPart>) {
            firstCallback.complete(value = Unit)
            if (parts.isEmpty()) {
                return
            }
            val text = joinSpeechParts(parts = parts.map { it.text })
            if (parts.all { it.isFinal }) {
                session.final(text = text)
            } else {
                session.partial(text = text)
            }
        }

        override fun error(code: String) {
            firstCallback.complete(value = Unit)
            session.fail(error = webSpeechError(code = code))
        }

        override fun ended() {
            firstCallback.complete(value = Unit)
            session.end()
        }
    }
}

private fun webSpeechError(code: String): SpeechError = when (code) {
    "not-allowed", "NotAllowedError", "SecurityError" -> SpeechError.PermissionDenied
    "service-not-allowed" -> SpeechError.ServiceNotAllowed
    "audio-capture", "NotFoundError" -> SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
    "no-speech" -> SpeechError.NoSpeech
    "language-not-supported" -> SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported)
    "network" -> SpeechError.Failed(
        cause = IllegalStateException(message = "Falló el servicio de reconocimiento del navegador (network)"),
    )
    else -> SpeechError.Failed(cause = IllegalStateException(message = "Falló el reconocimiento del navegador ($code)"))
}

/** Resultado de un sondeo que sí respondió: [present] es nulo si el navegador no puede saberlo aún. */
private class Probed(
    val present: Boolean?,
)
