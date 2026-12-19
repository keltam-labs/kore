package com.keltam.kore.speech

import kotlinx.coroutines.test.TestScope

internal open class VoiceModeFixture {
    protected val recognizer = FakeSpeechRecognizer()
    protected val updates = mutableListOf<VoiceModeUpdate>()

    protected fun TestScope.controller(recognizer: SpeechRecognizer = this@VoiceModeFixture.recognizer) =
        VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            corrections = SpeechCorrections {
                it.replace(
                    oldValue = "Mundo",
                    newValue = "mundo",
                )
            },
            onUpdate = { updates += it },
        )
}
