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
 * Entrega una frase por turno, compuesta solo por texto de [SpeechEvent.Final], y queda en pausa
 * hasta que la app llama a [resume]. Los parciales se muestran durante la escucha y se descartan
 * al cerrar la sesión. Si una continuación con voz queda sin confirmar, se descarta la frase
 * completa y se vuelve a escuchar tras [RelistenDelay] mientras el modo siga activo.
 * Llama a sus métodos desde el mismo contexto serializado que usa [scope] para entregar [onUpdate].
 *
 * @param idleTimeout tiempo de escucha sin voz antes de apagar el modo.
 * @param maxUtterance duración permitida desde la primera señal de voz.
 * @param finalTimeout plazo para confirmar la parada o entregar el resultado desde [SpeechRecognizer.stop].
 * La primera confirmación [SpeechEvent.Transcribing] inicia un nuevo plazo de la misma duración para
 * recibir el final. Por defecto son 5 segundos para motores Live y 60 para Chunked.
 * @param chunkedSilenceAllowance espera adicional entre tramos cuando el motor no da niveles.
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

    /** Cómo está el modo voz: el último estado que se avisó por [onUpdate]. */
    public var state: VoiceModeState = VoiceModeState()
        private set

    private val recognition =
        RecognitionSession(
            recognizer = speechRecognizer,
            scope = scope,
            finalTimeout = this.finalTimeout,
        )
    private var reopenJob: Job? = null

    /** La espera de [silence] desde la última voz: al cumplirse, se cierra la frase. */
    private var silenceJob: Job? = null

    /** La espera de [idleTimeout] desde la última voz: al cumplirse, se apaga. */
    private var idleJob: Job? = null

    /** La espera de [maxUtterance] desde la primera voz de la frase: al cumplirse, se cierra aunque siga sonando. */
    private var utteranceJob: Job? = null

    /** El reconocedor de esta sesión da el nivel del micrófono. */
    private var firstLevel = CompletableDeferred<Unit>()

    /** El texto confirmado de esta frase en las sesiones que ya terminaron. */
    private var carried: String = ""
    private var carriedAudio: SpeechAudio? = null

    /** El último parcial de esta sesión: uno igual no es voz nueva. */
    private var lastPartial: String = ""
    private var lastPartialAudio: SpeechAudio? = null

    /** En esta sesión hubo voz o texto: si se cierra, hay algo más que lo de [carried] por esperar. */
    private var voiceInSession: Boolean = false

    private var detector = newDetector()
    private var languageTag: String? = null

    /** Activa el modo voz y abre el primer turno en [languageTag]. Si ya estaba activo, no hace nada. */
    public fun start(languageTag: String): Unit {
        if (state.isOn || !scope.isActive) {
            return
        }
        requireLanguageTag(languageTag = languageTag)
        this.languageTag = languageTag
        detector = newDetector()
        openSession()
    }

    /** Deja de escuchar sin apagarse (se envía lo escrito o la frase y se espera la respuesta). */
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

    /** Abre otro turno desde la pausa. Si [languageTag] es nulo, conserva el idioma del turno anterior. */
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

    /** Apaga el modo voz y cancela la sesión activa. */
    public fun stop(): Unit {
        if (!state.isOn) {
            return
        }
        shutDown(ended = null)
    }

    /**
     * Abre una sesión del reconocedor. Con [reopening], la frase sigue: lo oído se conserva a la vista y la espera del
     * silencio sigue corriendo desde la última voz.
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
        // el ruido de la sala sigue siendo el mismo: empezar de cero tomaría como ruido a quien ya está hablando
        detector.recalibrate()
        if (!reopening) {
            silenceJob?.cancel()
        }
        recognition.start(
            languageTag = checkNotNull(value = languageTag),
            onStart = {
                update(
                    state = if (reopening ||
                        relistening
                    ) {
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
            // El motor aún puede confirmar que capturó voz con Transcribing o con el final.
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
                // El motor puede reconocer voz por debajo del umbral. Un parcial tardío no alarga la pausa.
                if (silenceJob?.isActive != true) {
                    onVoice()
                }
            }
            // Los parciales también detectan voz cuando el nivel es bajo o no está disponible.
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

    /** Llegó voz: la pausa y la espera de [idleTimeout] vuelven a contar desde ahora. */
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

    /** El usuario terminó de hablar: lo oído se entrega o, si esta sesión oyó algo, se pide su final. */
    private fun finishUtterance(waitForTerminal: Boolean = false) {
        when {
            recognition.stopRequested -> Unit
            // Se cierra con el texto acumulado si la reapertura no detectó voz.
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

    /** El reconocedor cerró por su cuenta con la frase a medias: lo oído se guarda y se sigue escuchando. */
    private fun carryOn(
        heard: String,
        audio: SpeechAudio?,
    ) {
        carried = heard
        carriedAudio = audio
        lastPartial = ""
        lastPartialAudio = null
        voiceInSession = false
        // la pausa cuenta desde la última voz; si no corría (sin parciales, o se estaba transcribiendo), desde ahora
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

    /** La frase terminó: sale una sola vez, con la corrección configurada, y el modo queda en pausa. */
    private fun deliver(
        utterance: String,
        audio: SpeechAudio? = carriedAudio,
    ) {
        val corrected = corrections.correct(text = utterance)
        closeSession()
        idleJob?.cancel()
        update(
            update = VoiceModeUpdate(
                // la frase ya no es lo que se oye: sale en `utterance` y queda en la conversación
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

    /** Corta la sesión en curso (o la espera para volver a escuchar), la pausa y lo oído: su fin ya no cuenta. */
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

    /** Lo oído de la frase hasta ahora, con lo de las sesiones anteriores. */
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
        /** Escuchando sin voz este tiempo, el modo voz se apaga. */
        public val DefaultIdleTimeout: Duration = 2.minutes

        /** El tope de una frase desde la primera voz. */
        public val DefaultMaxUtterance: Duration = 5.minutes

        /** La espera antes de volver a escuchar tras una sesión sin texto (un reconocedor que corta al instante). */
        public val RelistenDelay: Duration = 300.milliseconds

        /** La espera antes de reabrir con la frase a medias: la mínima para que el reconocedor suelte el micrófono. */
        public val ReopenDelay: Duration = 100.milliseconds

        /** Umbral para estimar la pausa a partir de niveles normalizados. */
        private const val MIN_LEVEL = 0.05f
        private const val RATIO = 2f

        private fun newDetector() = VoiceActivityDetector(
            minLevel = MIN_LEVEL,
            ratio = RATIO,
        )
    }
}
