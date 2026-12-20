package com.keltam.kore.speech

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Test recognizer controlled by [emit] and [end]. Use it in the serialized context that collects the flow. */
public class FakeSpeechRecognizer(
    override val availability: SpeechAvailability = SpeechAvailability.Available,
    override val partialCadence: SpeechPartialCadence = SpeechPartialCadence.Live,
    override val replaysOverlap: Boolean = false,
    override val endsWithUtterance: Boolean = false,
) : SpeechRecognizer {
    private var events: Channel<SpeechEvent>? = null
    private val languages = mutableListOf<String>()

    /** Language tags in collection start order. */
    public val languageTags: List<String> get() = languages.toList()

    /** Number of collections started. */
    public val listenCount: Int get() = languages.size

    /** Number of requests for a final result. */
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

    /** Queues an event and any accompanying audio if a session is active. */
    public fun emit(event: SpeechEvent): Unit {
        events?.trySend(element = event)
    }

    /** Captures a callback target for use even after the session ends or another session replaces it. */
    public fun captureCallback(): (SpeechEvent) -> Unit {
        val channel = checkNotNull(value = events)
        return { event -> channel.trySend(element = event) }
    }

    /** Closes the active session without a terminal event. */
    public fun end(): Unit {
        events?.close()
    }
}
