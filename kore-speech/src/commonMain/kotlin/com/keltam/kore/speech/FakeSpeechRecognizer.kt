package com.keltam.kore.speech

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Reconocedor de prueba controlado por [emit] y [end]. Úsalo desde el contexto serializado
 * en el que se colecciona el flujo.
 */
public class FakeSpeechRecognizer(
    override val availability: SpeechAvailability = SpeechAvailability.Available,
    override val partialCadence: SpeechPartialCadence = SpeechPartialCadence.Live,
    override val replaysOverlap: Boolean = false,
    override val endsWithUtterance: Boolean = false,
) : SpeechRecognizer {
    private var events: Channel<SpeechEvent>? = null
    private val languages = mutableListOf<String>()

    /** Etiquetas recibidas al comenzar cada colección, en orden. */
    public val languageTags: List<String> get() = languages.toList()

    /** Cantidad de colecciones iniciadas. */
    public val listenCount: Int get() = languages.size

    /** Cantidad de solicitudes de finalización. */
    public var stopCount: Int = 0
        private set

    override fun listen(languageTag: String): Flow<SpeechEvent> = listen(languageTag = languageTag) { true }

    internal fun listen(
        languageTag: String,
        accepts: (SpeechEvent) -> Boolean,
    ): Flow<SpeechEvent> = flow {
        requireLanguageTag(languageTag = languageTag)
        events?.let {
            it.trySend(element = SpeechEvent.Failure(error = SpeechError.Replaced))
            it.close()
        }
        val channel = Channel<SpeechEvent>(capacity = Channel.UNLIMITED)
        events = channel
        languages += languageTag
        try {
            for (event in channel) {
                if (!accepts(event)) {
                    continue
                }
                emit(value = event)
                if (event is SpeechEvent.Final || event is SpeechEvent.Failure) {
                    break
                }
            }
        } finally {
            channel.cancel()
            if (events === channel) {
                events = null
            }
        }
    }

    override fun stop() {
        if (events != null) {
            stopCount++
        }
    }

    /** Encola un evento, con su audio si lo incluye, si hay una sesión activa. */
    public fun emit(event: SpeechEvent): Unit {
        events?.trySend(element = event)
    }

    /** Captura el destino de un callback para invocarlo incluso después de cerrar o reemplazar la sesión. */
    public fun captureCallback(): (SpeechEvent) -> Unit {
        val channel = checkNotNull(value = events)
        return { event -> channel.trySend(element = event) }
    }

    /** Cierra la sesión activa sin un evento terminal. */
    public fun end(): Unit {
        events?.close()
    }
}
