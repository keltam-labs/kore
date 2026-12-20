package com.keltam.kore.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Delivers one utterance per turn using only [SpeechEvent.Final] text, then pauses until the app calls [resume].
 * Partial results appear while listening and expire when the session closes. If a spoken continuation remains
 * unconfirmed, discards the entire utterance and listens again after [RelistenDelay] while voice mode remains active.
 * Call these methods from the serialized context that [scope] uses to deliver [onUpdate].
 *
 * @param idleTimeout listening time without speech before voice mode turns off.
 * @param maxUtterance maximum duration from the first sign of speech.
 * @param finalTimeout time from [SpeechRecognizer.stop] to acknowledge stopping or deliver a result. The first
 *   [SpeechEvent.Transcribing] restarts the timeout for the final result. Defaults to 5 seconds for Live engines and
 *   60 for Chunked engines.
 * @param chunkedSilenceAllowance extra time between chunks when the engine supplies no levels.
 */
public class VoiceModeController(
    private val speechRecognizer: SpeechRecognizer,
    private val scope: CoroutineScope,
    private val onUpdate: (VoiceModeUpdate) -> Unit,
    public var silence: VoiceSilence = VoiceSilence(),
    public var idleTimeout: Duration = DefaultIdleTimeout,
    public var maxUtterance: Duration = DefaultMaxUtterance,
    private val corrections: SpeechCorrections = SpeechCorrections.Identity,
    finalTimeout: Duration? = null,
    public var chunkedSilenceAllowance: Duration = 3.seconds,
) {
    private val finalTimeout = finalTimeout ?: speechRecognizer.partialCadence.defaultFinalTimeout

    /** Last voice mode state reported through [onUpdate]. */
    public var state: VoiceModeState = VoiceModeState()
        private set

    private val recognition =
        RecognitionSession(
            recognizer = speechRecognizer,
            scope = scope,
            finalTimeout = this.finalTimeout,
        )
    private var reopenJob: Job? = null

    /** Close the utterance after [silence] since the last speech. */
    private var silenceJob: Job? = null

    /** Turn off after [idleTimeout] since the last speech. */
    private var idleJob: Job? = null

    /** Close the utterance after [maxUtterance] from speech onset even if speech continues. */
    private var utteranceJob: Job? = null

    /** The recognizer reports microphone levels for this session. */
    private var firstLevel = CompletableDeferred<Unit>()

    /** Confirmed text from completed sessions in this utterance. */
    private var carried: String = ""
    private var carriedAudio: SpeechAudio? = null

    /** Last partial result in this session. A duplicate does not indicate new speech. */
    private var lastPartial: String = ""
    private var lastPartialAudio: SpeechAudio? = null

    /** Speech or text in this session means we must wait for more than [carried] when it closes. */
    private var voiceInSession: Boolean = false

    private var detector = newDetector()
    private var languageTag: String? = null

    /** Enables voice mode and starts the first turn in [languageTag]. Does nothing if already active. */
    public fun start(languageTag: String): Unit {
        if (state.isOn || !scope.isActive) {
            return
        }
        requireLanguageTag(languageTag = languageTag)
        this.languageTag = languageTag
        detector = newDetector()
        openSession()
    }

    /** Pauses listening while waiting for a reply to typed or spoken text. */
    public fun pause(): Unit {
        if (!state.isOn || state.phase == VoiceModePhase.Paused) {
            return
        }
        closeSession()
        idleJob?.cancel()
        update(
            state = VoiceModeState(
                isOn = true,
                phase = VoiceModePhase.Paused,
            ),
        )
    }

    /** Starts another turn after a pause. A null [languageTag] keeps the previous language. */
    public fun resume(languageTag: String? = null): Unit {
        if (!state.isOn || state.phase != VoiceModePhase.Paused) {
            return
        }
        if (languageTag != null) {
            requireLanguageTag(languageTag = languageTag)
            this.languageTag = languageTag
        }
        openSession()
    }

    /** Turns off voice mode and cancels the active session. */
    public fun stop(): Unit {
        if (!state.isOn) {
            return
        }
        shutDown(ended = null)
    }

    /**
     * Opens a recognition session. When [reopening], keeps the ongoing utterance visible and measures silence from
     * the last speech.
     */
    private fun openSession(
        reopening: Boolean = false,
        relistening: Boolean = false,
    ) {
        if (!reopening || firstLevel.isCompleted) {
            firstLevel = CompletableDeferred()
        }
        lastPartial = ""
        lastPartialAudio = null
        voiceInSession = false
        // Keep the room noise estimate to avoid treating ongoing speech as noise.
        detector.recalibrate()
        if (!reopening) {
            silenceJob?.cancel()
        }
        recognition.start(
            languageTag = checkNotNull(value = languageTag),
            onStart = {
                update(
                    state = if (reopening || relistening) {
                        state.copy(
                            phase = VoiceModePhase.Listening,
                            level = null,
                            progress = null,
                        )
                    } else {
                        VoiceModeState(
                            isOn = true,
                            phase = VoiceModePhase.Preparing,
                        )
                    },
                )
            },
            onEvent = ::onEvent,
            onTerminal = ::onEvent,
        )
    }

    private fun onEvent(event: SpeechEvent?) {
        when (event) {
            is SpeechEvent.Preparing -> {
                idleJob?.cancel()
                update(
                    state = state.copy(
                        phase = VoiceModePhase.Preparing,
                        progress = event.progress,
                    ),
                )
            }
            SpeechEvent.Listening -> {
                if (idleJob?.isActive != true) {
                    armIdle()
                }
                update(
                    state = state.copy(
                        phase = VoiceModePhase.Listening,
                        progress = null,
                    ),
                )
            }
            is SpeechEvent.Level -> onLevel(level = event.value)
            SpeechEvent.Transcribing -> {
                voiceInSession = true
                silenceJob?.cancel()
                update(
                    state = state.copy(
                        phase = VoiceModePhase.Transcribing,
                        level = null,
                    ),
                )
            }
            // Transcribing or a final result can still confirm captured speech.
            SpeechEvent.SpeechEnded -> finishUtterance(waitForTerminal = true)
            is SpeechEvent.Partial -> onPartial(
                text = event.text,
                audio = event.audio,
            )
            is SpeechEvent.Final -> onSessionEnd(
                text = event.text,
                audio = event.audio,
                failure = null,
            )
            is SpeechEvent.Failure -> onSessionEnd(
                text = null,
                failure = event.error,
            )
            null -> onSessionEnd(
                text = null,
                failure = null,
            )
        }
    }

    private fun onLevel(level: Float) {
        firstLevel.complete(value = Unit)
        val isVoice = detector.isVoice(level = level)
        if (isVoice) {
            voiceInSession = true
        }
        if (isVoice && !recognition.stopRequested &&
            (state.phase == VoiceModePhase.Preparing || state.phase == VoiceModePhase.Listening)
        ) {
            onVoice()
            update(
                state = state.copy(
                    phase = VoiceModePhase.Listening,
                    progress = null,
                    level = level,
                ),
            )
        } else if (state.phase == VoiceModePhase.Listening) {
            update(state = state.copy(level = level))
        }
    }

    private fun onPartial(
        text: String,
        audio: SpeechAudio?,
    ) {
        val partial = text.trim()
        if (partial.isEmpty()) {
            return
        }
        if (partial == lastPartial) {
            if (audio != null && audio != lastPartialAudio) {
                lastPartialAudio = audio
                update(
                    update = VoiceModeUpdate(
                        state = state,
                        audio = audio,
                    ),
                )
            }
            return
        }
        lastPartialAudio = audio
        val hasNewWords = partial.wordCount() > lastPartial.wordCount()
        val hasLevels = firstLevel.isCompleted
        val startsListening = state.phase == VoiceModePhase.Preparing && !recognition.stopRequested
        lastPartial = partial
        voiceInSession = true
        when {
            startsListening -> onVoice()
            recognition.stopRequested || state.phase != VoiceModePhase.Listening -> Unit
            hasLevels && speechRecognizer.partialCadence == SpeechPartialCadence.Chunked -> {
                // The engine may detect quiet speech. A late partial result must not extend the pause.
                if (silenceJob?.isActive != true) {
                    onVoice()
                }
            }
            // Partial results also indicate speech when levels are low or unavailable.
            !hasLevels || hasNewWords -> onVoice()
            silenceJob?.isActive != true -> armSilence()
        }
        val listening = if (startsListening) {
            state.copy(
                phase = VoiceModePhase.Listening,
                progress = null,
            )
        } else {
            state
        }
        update(
            update = VoiceModeUpdate(
                state = listening.copy(heard = corrections.correct(text = phrase())),
                audio = audio,
            ),
        )
    }

    /** Speech restarts both the silence timer and [idleTimeout]. */
    private fun onVoice() {
        voiceInSession = true
        armIdle()
        armSilence()
        armMaxUtterance()
    }

    private fun armSilence() {
        silenceJob?.cancel()
        val wait = silence.after(
            text = phrase(),
            languageTag = checkNotNull(value = languageTag),
        )
        silenceJob = scope.launch {
            delay(duration = wait)
            if (!firstLevel.isCompleted && speechRecognizer.partialCadence == SpeechPartialCadence.Chunked) {
                withTimeoutOrNull(timeout = chunkedSilenceAllowance) { firstLevel.await() }
            }
            finishUtterance()
        }
    }

    private fun armIdle() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(duration = idleTimeout)
            if (recognition.stopRequested || state.phase == VoiceModePhase.Transcribing) {
                armIdle()
                return@launch
            }
            if (phrase().isNotEmpty()) {
                finishUtterance()
            } else {
                shutDown(ended = VoiceModeEnd.Idle)
            }
        }
    }

    private fun armMaxUtterance() {
        if (utteranceJob?.isActive == true) {
            return
        }
        utteranceJob = scope.launch {
            delay(duration = maxUtterance)
            finishUtterance()
        }
    }

    /** Deliver the utterance or request a final result if this session detected speech. */
    private fun finishUtterance(waitForTerminal: Boolean = false) {
        when {
            recognition.stopRequested -> Unit
            // Use the accumulated text if reopening detected no speech.
            !waitForTerminal && carried.isNotEmpty() && !voiceInSession -> deliver(utterance = carried)
            state.phase == VoiceModePhase.Listening -> {
                recognition.requestFinal(restartDeadline = true) {
                    update(
                        state = state.copy(
                            phase = VoiceModePhase.Transcribing,
                            level = null,
                        ),
                    )
                }
            }
        }
    }

    private fun onSessionEnd(
        text: String?,
        failure: SpeechError?,
        audio: SpeechAudio? = null,
    ) {
        val confirmed = text?.trim().orEmpty()
        val timedOut = failure == SpeechError.FinalTimeout
        val fatal = failure?.takeUnless { it == SpeechError.NoSpeech || timedOut }
        when {
            fatal != null -> {
                if (carried.isNotEmpty() && !voiceInSession) {
                    deliver(utterance = carried)
                }
                shutDown(ended = VoiceModeEnd.Failed(error = fatal))
            }
            confirmed.isNotEmpty() -> {
                val heard = phrase(next = confirmed)
                if (recognition.stopRequested || speechRecognizer.endsWithUtterance) {
                    deliver(
                        utterance = heard,
                        audio = audio,
                    )
                } else {
                    carryOn(
                        heard = heard,
                        audio = audio,
                    )
                }
            }
            carried.isNotEmpty() && !voiceInSession && !timedOut -> deliver(utterance = carried)
            else -> {
                val retryError = failure ?: SpeechError.NoSpeech.takeIf { carried.isNotEmpty() }
                closeSession()
                if (idleJob?.isActive != true) {
                    armIdle()
                }
                reopenJob = scope.launch {
                    delay(duration = RelistenDelay)
                    recognition.awaitCleanup()
                    openSession(relistening = true)
                }
                update(
                    update = VoiceModeUpdate(
                        state = state.copy(
                            phase = VoiceModePhase.Listening,
                            level = null,
                            heard = "",
                            progress = null,
                        ),
                        retryError = retryError,
                    ),
                )
            }
        }
    }

    /** The recognizer closed mid-utterance. Keep the transcript and continue listening. */
    private fun carryOn(
        heard: String,
        audio: SpeechAudio?,
    ) {
        carried = heard
        carriedAudio = audio
        lastPartial = ""
        lastPartialAudio = null
        voiceInSession = false
        // Measure from the last speech or start now if there was no timer during transcription or before partial
        // results.
        if (silenceJob?.isActive != true) {
            armSilence()
        }
        if (idleJob?.isActive != true) {
            armIdle()
        }
        reopenJob = scope.launch {
            delay(duration = ReopenDelay)
            openSession(reopening = true)
        }
        update(
            update = VoiceModeUpdate(
                state = state.copy(
                    phase = VoiceModePhase.Listening,
                    level = null,
                    heard = corrections.correct(text = heard),
                ),
                audio = audio,
            ),
        )
    }

    /** Deliver the corrected utterance once and pause voice mode. */
    private fun deliver(
        utterance: String,
        audio: SpeechAudio? = carriedAudio,
    ) {
        val corrected = corrections.correct(text = utterance)
        closeSession()
        idleJob?.cancel()
        update(
            update = VoiceModeUpdate(
                // The conversation now holds the text delivered in `utterance`. Clear the live transcript.
                state = VoiceModeState(
                    isOn = true,
                    phase = VoiceModePhase.Paused,
                ),
                utterance = corrected,
                audio = audio,
            ),
        )
    }

    private fun shutDown(ended: VoiceModeEnd?) {
        closeSession()
        idleJob?.cancel()
        idleJob = null
        update(
            update = VoiceModeUpdate(
                state = VoiceModeState(),
                ended = ended,
            ),
        )
    }

    /** Cancel the session or pending restart, clear the timer and transcript, and ignore completion. */
    private fun closeSession() {
        recognition.cancel()
        carried = ""
        carriedAudio = null
        lastPartial = ""
        lastPartialAudio = null
        voiceInSession = false
        silenceJob?.cancel()
        silenceJob = null
        utteranceJob?.cancel()
        utteranceJob = null
        reopenJob?.cancel()
        reopenJob = null
    }

    /** Transcript so far, including previous sessions. */
    private fun phrase(next: String = lastPartial): String = continueSpeech(
        carried = carried,
        next = next,
        replaysOverlap = speechRecognizer.replaysOverlap,
    )

    private fun update(state: VoiceModeState) = update(update = VoiceModeUpdate(state = state))

    private fun update(update: VoiceModeUpdate) {
        state = update.state
        onUpdate(update)
    }

    public companion object {
        /** Time without speech before voice mode turns off. */
        public val DefaultIdleTimeout: Duration = 2.minutes

        /** Maximum utterance duration from speech onset. */
        public val DefaultMaxUtterance: Duration = 5.minutes

        /** Delay before listening again after an empty session to handle immediate closures. */
        public val RelistenDelay: Duration = 300.milliseconds

        /** Minimum delay for microphone release before reopening mid-utterance. */
        public val ReopenDelay: Duration = 100.milliseconds

        /** Threshold for estimating pauses from normalized levels. */
        private const val MIN_LEVEL = 0.05f
        private const val RATIO = 2f

        private fun newDetector() = VoiceActivityDetector(
            minLevel = MIN_LEVEL,
            ratio = RATIO,
        )
    }
}
