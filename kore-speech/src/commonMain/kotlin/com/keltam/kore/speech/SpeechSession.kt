package com.keltam.kore.speech

/**
 * Normaliza eventos de un motor dentro de su contexto serializado.
 * Conserva el último parcial, emite un solo evento terminal y ejecuta [onFinished] una vez.
 */
internal class SpeechSession(
    private val emit: (SpeechEvent) -> Unit,
    private val onFinished: () -> Unit,
) {
    private var heard = ""
    private var heardAudio: SpeechAudio? = null
    var isFinished: Boolean = false
        private set

    fun preparing(progress: Float?) = report(event = SpeechEvent.Preparing(progress = progress))

    fun ready() = report(event = SpeechEvent.Listening)

    fun speechEnded() = report(event = SpeechEvent.SpeechEnded)

    fun partial(
        text: String,
        audio: SpeechAudio? = null,
    ) {
        val trimmed = text.trim()
        if (isFinished || trimmed.isEmpty() || (trimmed == heard && audio == heardAudio)) {
            return
        }
        heard = trimmed
        heardAudio = audio
        emit(
            SpeechEvent.Partial(
                text = trimmed,
                audio = audio,
            ),
        )
    }

    fun final(
        text: String,
        audio: SpeechAudio? = null,
    ) {
        val result = text.trim()
        finish(
            event = if (result.isEmpty()) {
                SpeechEvent.Failure(
                    error = SpeechError.NoSpeech,
                )
            } else {
                SpeechEvent.Final(
                    text = result,
                    audio = audio,
                )
            },
        )
    }

    fun end() = final(text = "")

    fun fail(error: SpeechError) {
        finish(event = SpeechEvent.Failure(error = error))
    }

    fun cancel() = finish(event = null)

    private fun report(event: SpeechEvent) {
        if (!isFinished) {
            emit(event)
        }
    }

    private fun finish(event: SpeechEvent?) {
        if (isFinished) {
            return
        }
        isFinished = true
        try {
            if (event != null) {
                emit(event)
            }
        } finally {
            onFinished()
        }
    }
}
