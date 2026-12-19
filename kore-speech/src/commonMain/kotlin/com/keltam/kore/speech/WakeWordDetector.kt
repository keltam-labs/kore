package com.keltam.kore.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Escucha hasta una activación y entrega la orden a [onDetected] tras liberar la captura.
 * Llama a [start] y [stop] desde el contexto serializado de [scope].
 * Confía en el contrato de [WakeWordRecognizer.listen]: un [SpeechEvent.Partial] cuyo texto es la frase sin orden
 * abre [WakeWordState.AwaitingCommand]. Un reconocedor que emite parciales provisionales sin filtrar puede abrirlo
 * antes de tiempo; se cierra con el [SpeechEvent.Final].
 */
public class WakeWordDetector(
    private val recognizer: WakeWordRecognizer,
    private val wakeWord: WakeWord,
    private val scope: CoroutineScope,
    private val onDetected: (WakeWordMatch) -> Unit,
) {
    private val matcher = WakeWordMatcher(wakeWord)
    private val current = MutableStateFlow<WakeWordState>(WakeWordState.Off())
    private var job: Job? = null

    /** Estado observable de la escucha. */
    public val state: StateFlow<WakeWordState> = current.asStateFlow()

    /** Empieza a escuchar. Si ya hay una sesión activa, la conserva. */
    public fun start(languageTag: String) {
        requireLanguageTag(languageTag)
        if (job?.isActive == true) {
            return
        }
        val listening = scope.launch(start = CoroutineStart.LAZY) {
            var match: WakeWordMatch? = null
            var error: SpeechError? = null
            val session = SpeechSession(
                emit = { event ->
                    when (event) {
                        is SpeechEvent.Preparing -> current.value = WakeWordState.Preparing(event.progress)
                        SpeechEvent.Listening -> current.value = WakeWordState.Listening
                        is SpeechEvent.Partial -> {
                            if (matcher.find(event.text) == WakeWordMatch()) {
                                current.value = WakeWordState.AwaitingCommand(event.text, event.audio)
                            }
                        }
                        is SpeechEvent.Final -> match = matcher.find(event.text)?.copy(audio = event.audio)
                        is SpeechEvent.Failure -> error = event.error
                        else -> Unit
                    }
                },
                onFinished = {},
            )
            try {
                current.value = WakeWordState.Preparing()
                recognizer
                    .listen(wakeWord, languageTag)
                    .catch { emit(SpeechEvent.Failure(SpeechError.Failed(it))) }
                    .takeWhile { event ->
                        coroutineContext.ensureActive()
                        when (event) {
                            is SpeechEvent.Preparing -> session.preparing(event.progress)
                            SpeechEvent.Listening -> session.ready()
                            is SpeechEvent.Partial -> session.partial(event.text, event.audio)
                            is SpeechEvent.Final -> session.final(event.text, event.audio)
                            is SpeechEvent.Failure -> session.fail(event.error)
                            else -> Unit
                        }
                        !session.isFinished
                    }.collect {}
            } finally {
                if (job === coroutineContext[Job]) {
                    job = null
                    current.value = WakeWordState.Off(error)
                }
            }
            coroutineContext.ensureActive()
            match?.let(onDetected)
        }
        job = listening
        if (!listening.start() && job === listening) {
            job = null
        }
    }

    /** Cancela la escucha. */
    public fun stop() {
        val previous = job
        job = null
        previous?.cancel()
        current.value = WakeWordState.Off()
    }
}
