package com.gucodero.kore.speech

/**
 * Normaliza eventos de un motor dentro de su contexto serializado.
 * Conserva el último parcial, emite un solo evento terminal y ejecuta [onFinished] una vez.
 */
internal class SpeechSession(
    private val emit: (SpeechEvent) -> Unit,
    private val onFinished: () -> Unit,
) {
    private var heard = ""
    var isFinished: Boolean = false
        private set

    fun preparing(progress: Float?) = report(SpeechEvent.Preparing(progress))
    fun ready() = report(SpeechEvent.Listening)
    fun level(value: Float) = report(SpeechEvent.Level(value.coerceIn(0f, 1f)))
    fun speechEnded() = report(SpeechEvent.SpeechEnded)
    fun transcribing() = report(SpeechEvent.Transcribing)

    fun partial(text: String) {
        val trimmed = text.trim()
        if (isFinished || trimmed.isEmpty() || trimmed == heard) return
        heard = trimmed
        emit(SpeechEvent.Partial(trimmed))
    }

    fun final(text: String) {
        val result = text.trim().ifEmpty { heard }
        finish(if (result.isEmpty()) SpeechEvent.Failure(SpeechError.NoSpeech) else SpeechEvent.Final(result))
    }

    fun end() = final("")

    fun fail(error: SpeechError, recoverPartial: Boolean = true) {
        if (error == SpeechError.NoSpeech && recoverPartial) end() else finish(SpeechEvent.Failure(error))
    }

    fun cancel() = finish(null)

    private fun report(event: SpeechEvent) {
        if (!isFinished) emit(event)
    }

    private fun finish(event: SpeechEvent?) {
        if (isFinished) return
        isFinished = true
        try {
            if (event != null) emit(event)
        } finally {
            onFinished()
        }
    }
}
