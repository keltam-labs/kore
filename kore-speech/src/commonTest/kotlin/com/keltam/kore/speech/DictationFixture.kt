package com.keltam.kore.speech

import kotlinx.coroutines.test.TestScope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal open class DictationFixture {
    protected val recognizer = FakeSpeechRecognizer()

    /** El campo del ViewModel: lo que el controlador lee y lo que escribe con cada cambio. */
    protected var field = ""
    protected val updates = mutableListOf<DictationUpdate>()

    protected fun TestScope.controller(
        maxLength: Int = Int.MAX_VALUE,
        maxDuration: Duration = 300.seconds,
        finalTimeout: Duration = 5.seconds,
        engine: SpeechRecognizer = recognizer,
    ) = DictationController(
        speechRecognizer = engine,
        scope = backgroundScope,
        currentText = { field },
        corrections = SpeechCorrections {
            it.replace(
                oldValue = "Mundo",
                newValue = "mundo",
            )
        },
        onUpdate = { update ->
            updates += update
            update.text?.let { field = it }
        },
        maxLength = maxLength,
        maxDuration = maxDuration,
        finalTimeout = finalTimeout,
    )

    protected companion object {
        const val PROGRESS = 0.45f
        const val MAX_LENGTH = 10
        const val LEVEL = 0.6f
    }
}
