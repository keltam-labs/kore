package com.keltam.kore.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlin.time.Duration

/** Coordinates listening and previous session cleanup in the controller's serialized context. */
internal class RecognitionSession(
    private val recognizer: SpeechRecognizer,
    private val scope: CoroutineScope,
    private val finalTimeout: Duration,
) {
    private var current: Listen? = null

    /** The previous collection may still be releasing the microphone after publishing its result. */
    private var cleanup: Job? = null

    val collecting: Boolean get() = current?.collecting == true

    /** Ending a session after a stop request completes the utterance. */
    var stopRequested = false
        private set

    fun start(
        languageTag: String,
        onStart: () -> Unit,
        onEvent: (SpeechEvent) -> Unit,
        onTerminal: (SpeechEvent?) -> Unit,
        maxDuration: Duration? = null,
        onMaxDuration: () -> Unit = {},
        onCancelled: () -> Unit = {},
    ) {
        val session = Listen(onTerminal = onTerminal)
        stopRequested = false
        current = session
        session.collection = scope.launch(start = CoroutineStart.LAZY) {
            try {
                awaitCleanup()
                if (current !== session) {
                    return@launch
                }
                session.collecting = true
                if (maxDuration != null) {
                    session.timer = launch duration@{
                        delay(duration = maxDuration)
                        if (current !== session) {
                            return@duration
                        }
                        onMaxDuration()
                        requestFinal()
                    }
                }
                session.collectSession(
                    languageTag = languageTag,
                    onEvent = onEvent,
                )
                if (current === session) {
                    session.finish(event = null)
                }
            } finally {
                session.timer?.cancel()
                if (current === session) {
                    current = null
                    onCancelled()
                }
            }
        }
        onStart()
        session.collection.start()
    }

    suspend fun awaitCleanup() {
        cleanup?.join()
        cleanup = null
    }

    fun requestFinal(
        restartDeadline: Boolean = false,
        beforeStop: () -> Unit = {},
    ) {
        val session = current ?: return
        if (stopRequested) {
            return
        }
        stopRequested = true
        beforeStop()
        if (current !== session) {
            return
        }
        if (restartDeadline || !session.captureEnded) {
            session.awaitFinalDeadline()
        }
        recognizer.stop()
    }

    fun cancel() {
        stopRequested = false
        val session = current ?: return
        current = null
        session.timer?.cancel()
        session.collection.cancel()
    }

    private inner class Listen(
        val onTerminal: (SpeechEvent?) -> Unit,
    ) {
        lateinit var collection: Job
        var timer: Job? = null
        var collecting = false
        var captureEnded = false

        suspend fun collectSession(
            languageTag: String,
            onEvent: (SpeechEvent) -> Unit,
        ) {
            recognizer
                .listen(languageTag = languageTag)
                .catch { emit(value = SpeechEvent.Failure(error = SpeechError.Failed(cause = it))) }
                .takeWhile { event ->
                    if (current !== this) {
                        return@takeWhile false
                    }
                    if (event is SpeechEvent.Final || event is SpeechEvent.Failure) {
                        finish(event = event)
                        return@takeWhile false
                    }
                    // The first capture acknowledgement starts a full timeout for the final result.
                    if (event == SpeechEvent.Transcribing && !captureEnded) {
                        captureEnded = true
                        awaitFinalDeadline()
                    }
                    onEvent(event)
                    true
                }.collect {}
        }

        fun awaitFinalDeadline() {
            timer?.cancel()
            timer = scope.launch {
                delay(duration = finalTimeout)
                if (current === this@Listen) {
                    finishTimedOutSession()
                }
            }
        }

        private fun finishTimedOutSession() {
            current = null
            cleanup = collection
            collection.cancel()
            onTerminal(SpeechEvent.Failure(error = SpeechError.FinalTimeout))
        }

        fun finish(event: SpeechEvent?) {
            current = null
            timer?.cancel()
            cleanup = collection
            onTerminal(event)
        }
    }
}
