package com.keltam.kore.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Reconocedor de activación para pruebas en un contexto serializado. */
public class FakeWakeWordRecognizer(
    override val availability: SpeechAvailability = SpeechAvailability.Available,
) : WakeWordRecognizer {
    private val recognizer = FakeSpeechRecognizer(availability)

    /** Cantidad de escuchas iniciadas. */
    public val listenCount: Int get() = recognizer.listenCount

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> = flow {
        val unavailable = availability as? SpeechAvailability.Unavailable
        if (unavailable != null) {
            emit(SpeechEvent.Failure(SpeechError.Unavailable(unavailable.reason)))
        } else {
            val matcher = WakeWordMatcher(wakeWord)
            var awaitingCommand = false
            emitAll(
                recognizer.listen(languageTag) { event ->
                    when (event) {
                        is SpeechEvent.Partial -> {
                            val startsWait = !awaitingCommand && matcher.find(event.text) == WakeWordMatch()
                            if (startsWait) {
                                awaitingCommand = true
                            }
                            startsWait
                        }
                        is SpeechEvent.Final -> matcher.find(event.text) != null
                        else -> true
                    }
                },
            )
        }
    }

    /** Entrega un evento de prueba a la escucha activa, con su audio si lo incluye. */
    public fun emit(event: SpeechEvent): Unit = recognizer.emit(event)
}
