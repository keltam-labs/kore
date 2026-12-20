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
 * Listens for a wake phrase and sends the command to [onDetected] after releasing capture. Call [start] and [stop] in
 * the serialized context of [scope]. Under the [WakeWordRecognizer.listen] contract, a [SpeechEvent.Partial]
 * containing the phrase alone opens [WakeWordState.AwaitingCommand]. Unfiltered provisional results may open it
 * prematurely. [SpeechEvent.Final] closes it.
 */
public class WakeWordDetector(
    private val recognizer: WakeWordRecognizer,
    private val wakeWord: WakeWord,
    private val scope: CoroutineScope,
    private val onDetected: (WakeWordMatch) -> Unit,
) {
    private val matcher = WakeWordMatcher(wakeWord = wakeWord)
    private val current = MutableStateFlow<WakeWordState>(value = WakeWordState.Off())
    private var job: Job? = null

    /** Observable listening state. */
    public val state: StateFlow<WakeWordState> = current.asStateFlow()

    /** Starts listening or keeps the current session if active. */
    public fun start(languageTag: String) {
        requireLanguageTag(languageTag = languageTag)
        if (job?.isActive == true) {
            return
        }
        val listening = scope.launch(start = CoroutineStart.LAZY) {
            var match: WakeWordMatch? = null
            var error: SpeechError? = null
            val session = SpeechSession(
                emit = { event ->
                    when (event) {
                        is SpeechEvent.Preparing -> current.value = WakeWordState.Preparing(progress = event.progress)
                        SpeechEvent.Listening -> current.value = WakeWordState.Listening
                        is SpeechEvent.Partial -> {
                            if (matcher.find(text = event.text) == WakeWordMatch()) {
                                current.value = WakeWordState.AwaitingCommand(
                                    text = event.text,
                                    audio = event.audio,
                                )
                            }
                        }
                        is SpeechEvent.Final -> match = matcher.find(text = event.text)?.copy(audio = event.audio)
                        is SpeechEvent.Failure -> error = event.error
                        else -> Unit
                    }
                },
                onFinished = {},
            )
            try {
                current.value = WakeWordState.Preparing()
                recognizer
                    .listen(
                        wakeWord = wakeWord,
                        languageTag = languageTag,
                    ).catch { emit(value = SpeechEvent.Failure(error = SpeechError.Failed(cause = it))) }
                    .takeWhile { event ->
                        coroutineContext.ensureActive()
                        when (event) {
                            is SpeechEvent.Preparing -> session.preparing(progress = event.progress)
                            SpeechEvent.Listening -> session.ready()
                            is SpeechEvent.Partial -> session.partial(
                                text = event.text,
                                audio = event.audio,
                            )
                            is SpeechEvent.Final -> session.final(
                                text = event.text,
                                audio = event.audio,
                            )
                            is SpeechEvent.Failure -> session.fail(error = event.error)
                            else -> Unit
                        }
                        !session.isFinished
                    }.collect {}
            } finally {
                if (job === coroutineContext[Job]) {
                    job = null
                    current.value = WakeWordState.Off(error = error)
                }
            }
            coroutineContext.ensureActive()
            match?.let(block = onDetected)
        }
        job = listening
        if (!listening.start() && job === listening) {
            job = null
        }
    }

    /** Cancels listening. */
    public fun stop() {
        val previous = job
        job = null
        previous?.cancel()
        current.value = WakeWordState.Off()
    }
}
