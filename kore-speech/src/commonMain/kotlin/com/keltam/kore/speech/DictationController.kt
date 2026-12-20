package com.keltam.kore.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Applies partial and final results to an editable field. Preserves user edits and requests a final result only once
 * when typing resumes. Call these methods from the serialized context that [scope] uses to deliver [onUpdate].
 *
 * @param currentText returns the current field contents.
 * @param maxLength character limit for dictation. Typed text survives even if it exceeds this limit.
 * @param maxDuration maximum session duration, including preparation.
 * @param finalTimeout time to acknowledge a stop or deliver a result. Defaults to a cadence-dependent timeout. The
 *   first [SpeechEvent.Transcribing] starts a full timeout for the result.
 */
public class DictationController(
    private val speechRecognizer: SpeechRecognizer,
    private val scope: CoroutineScope,
    private val currentText: () -> String,
    private val onUpdate: (DictationUpdate) -> Unit,
    private val maxLength: Int = Int.MAX_VALUE,
    private val corrections: SpeechCorrections = SpeechCorrections.Identity,
    private val maxDuration: Duration = 5.minutes,
    private val finalTimeout: Duration = speechRecognizer.partialCadence.defaultFinalTimeout,
) {
    /** Last microphone state reported through [onUpdate]. */
    public var state: DictationState = DictationState()
        private set

    private val recognition =
        RecognitionSession(
            recognizer = speechRecognizer,
            scope = scope,
            finalTimeout = finalTimeout,
        )

    /** Field contents at the start of dictation. Each partial result adds the entire transcript to this text. */
    private var textBefore: String = ""

    /** Prefix from the last partial result, excluding the typed suffix kept for the next update. */
    private var lastDictated: String = ""

    /** The user typed during dictation. We already requested a final result and skip review for incoming text. */
    private var typedDuringDictation: Boolean = false

    /** Starts dictation in [languageTag] using the current field contents and replaces any previous session. */
    public fun start(languageTag: String): Unit {
        requireLanguageTag(languageTag = languageTag)
        if (!scope.isActive) {
            return
        }
        recognition.cancel()
        textBefore = currentText()
        lastDictated = textBefore
        typedDuringDictation = false
        Session().start(languageTag = languageTag)
    }

    private inner class Session {
        private var expired = false

        fun start(languageTag: String) {
            recognition.start(
                languageTag = languageTag,
                onStart = { update(update = DictationUpdate(state = DictationState(isListening = true))) },
                maxDuration = maxDuration,
                onMaxDuration = { expired = true },
                onCancelled = { update(update = DictationUpdate(state = DictationState())) },
                onEvent = ::onEvent,
                onTerminal = ::handleTerminal,
            )
        }

        private fun handleTerminal(event: SpeechEvent?) {
            val hasDraft = event is SpeechEvent.Failure && event.error == SpeechError.NoSpeech &&
                lastDictated.removePrefix(prefix = textBefore).isNotBlank() &&
                currentText().startsWith(prefix = lastDictated)
            if (event == null || hasDraft) {
                if (expired) {
                    finish(spoken = state.heard)
                } else {
                    update(update = DictationUpdate(state = DictationState()))
                }
            } else if (expired && event is SpeechEvent.Failure && event.error != SpeechError.Replaced) {
                finish(
                    spoken = state.heard,
                    error = event.error,
                )
            } else {
                onEvent(event = event)
            }
        }
    }

    /** Requests a final result or cancels the session if it is still preparing. */
    public fun stop(): Unit {
        if (!state.isListening) {
            return
        }
        if (!recognition.collecting || (state.isPreparing && !state.isTranscribing)) {
            cancel()
        } else {
            recognition.requestFinal()
        }
    }

    /** Stops immediately on send, exit or permission loss and leaves the field unchanged. */
    public fun cancel(): Unit {
        recognition.cancel()
        update(update = DictationUpdate(state = DictationState()))
    }

    /** Cancel on the voice toolbar stops dictation and restores the original field contents. */
    public fun discard(): Unit {
        if (!state.isListening) {
            return
        }
        recognition.cancel()
        update(
            update = DictationUpdate(
                state = DictationState(),
                text = textBefore,
            ),
        )
    }

    /** When the user types, calls [stop] once per session. */
    public fun onUserTyped(): Unit {
        if (!state.isListening || typedDuringDictation) {
            return
        }
        typedDuringDictation = true
        stop()
    }

    private fun onEvent(event: SpeechEvent) {
        when (event) {
            is SpeechEvent.Preparing -> {
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            isPreparing = true,
                            progress = event.progress,
                        ),
                    ),
                )
            }
            SpeechEvent.Listening -> {
                update(update = DictationUpdate(state = DictationState(isListening = true)))
            }
            // Only report levels while listening.
            is SpeechEvent.Level ->
                if (state.isListening && !state.isPreparing) {
                    update(update = DictationUpdate(state = state.copy(level = event.value)))
                }
            SpeechEvent.Transcribing ->
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            isPreparing = true,
                            isTranscribing = true,
                            heard = state.heard,
                        ),
                    ),
                )
            SpeechEvent.SpeechEnded -> Unit
            is SpeechEvent.Partial -> {
                val spoken = corrections.correct(text = event.text)
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            level = state.level,
                            heard = spoken,
                        ),
                        text = dictated(spoken = spoken),
                        audio = event.audio,
                    ),
                )
            }
            is SpeechEvent.Final -> finish(
                spoken = corrections.correct(text = event.text),
                audio = event.audio,
            )
            is SpeechEvent.Failure -> {
                update(
                    update = DictationUpdate(
                        state = DictationState(),
                        error = event.error,
                    ),
                )
            }
        }
    }

    private fun finish(
        spoken: String,
        error: SpeechError? = null,
        audio: SpeechAudio? = null,
    ) {
        val current = currentText()
        val canAppend = current.startsWith(prefix = lastDictated)
        val text = dictated(
            spoken = spoken,
            current = current,
        )
        update(
            update = DictationUpdate(
                state = DictationState(),
                text = text,
                isFinal = true,
                needsReview =
                    !typedDuringDictation && canAppend && lastDictated.removePrefix(prefix = textBefore).isNotBlank(),
                error = error,
                audio = audio,
            ),
        )
    }

    /**
     * Replaces the previous partial result with [spoken]. Keeps any text typed after the last partial result. If the
     * user edited the dictation itself, leaves the field untouched.
     */
    private fun dictated(
        spoken: String,
        current: String = currentText(),
    ): String {
        if (!current.startsWith(prefix = lastDictated)) {
            return current
        }
        val typed = current.removePrefix(prefix = lastDictated)
        val available = maxLength.coerceAtLeast(minimumValue = 0) - typed.length
        val next = if (available > textBefore.length) {
            textBefore.withDictation(spoken = spoken).take(n = available)
        } else {
            textBefore
        }
        lastDictated = next
        return next + typed
    }

    private fun update(update: DictationUpdate) {
        state = update.state
        onUpdate(update)
    }
}
