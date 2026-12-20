package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Test wake word recognizer for use in a serialized context. */
public class FakeWakeWordRecognizer(
    override val availability: SpeechAvailability = SpeechAvailability.Available,
) : WakeWordRecognizer {
    private val recognizer = FakeSpeechRecognizer(availability = availability)

    /** Number of listening sessions started. */
    public val listenCount: Int get() = recognizer.listenCount

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> = flow {
        val unavailable = availability as? SpeechAvailability.Unavailable
        if (unavailable != null) {
            emit(value = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = unavailable.reason)))
        } else {
            val matcher = WakeWordMatcher(wakeWord = wakeWord)
            var awaitingCommand = false
            emitAll(
                flow = recognizer.listen(languageTag = languageTag) { event ->
                    when (event) {
                        is SpeechEvent.Partial -> {
                            val startsWait = !awaitingCommand && matcher.find(text = event.text) == WakeWordMatch()
                            if (startsWait) {
                                awaitingCommand = true
                            }
                            startsWait
                        }
                        is SpeechEvent.Final -> matcher.find(text = event.text) != null
                        else -> true
                    }
                },
            )
        }
    }

    /** Delivers a test event and any accompanying audio to the active listener. */
    public fun emit(event: SpeechEvent): Unit = recognizer.emit(event = event)
}
