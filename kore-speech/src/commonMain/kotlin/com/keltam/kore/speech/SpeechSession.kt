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

    fun preparing(progress: Float?) = report(SpeechEvent.Preparing(progress))

    fun ready() = report(SpeechEvent.Listening)

    fun speechEnded() = report(SpeechEvent.SpeechEnded)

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
        emit(SpeechEvent.Partial(trimmed, audio))
    }

    fun final(
        text: String,
        audio: SpeechAudio? = null,
    ) {
        val result = text.trim()
        finish(if (result.isEmpty()) SpeechEvent.Failure(SpeechError.NoSpeech) else SpeechEvent.Final(result, audio))
    }

    fun end() = final("")

    fun fail(error: SpeechError) {
        finish(SpeechEvent.Failure(error))
    }

    fun cancel() = finish(null)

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
