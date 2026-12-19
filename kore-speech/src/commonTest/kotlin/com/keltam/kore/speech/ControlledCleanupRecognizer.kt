package com.keltam.kore.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** Retiene la limpieza de la primera escucha hasta que la prueba permite volver a abrir el micrófono. */
internal class ControlledCleanupRecognizer(
    recognizer: SpeechRecognizer,
    private val firstSession: suspend FlowCollector<SpeechEvent>.() -> Unit,
) : SpeechRecognizer by recognizer {
    val cleaningUp = CompletableDeferred<Unit>()
    val finishCleanup = CompletableDeferred<Unit>()
    var listenCount = 0
        private set

    override fun listen(languageTag: String) = flow<SpeechEvent> {
        listenCount++
        if (listenCount == 1) {
            try {
                firstSession()
            } finally {
                withContext(context = NonCancellable) {
                    cleaningUp.complete(value = Unit)
                    finishCleanup.await()
                }
            }
        }
        emit(value = SpeechEvent.Listening)
        awaitCancellation()
    }
}
