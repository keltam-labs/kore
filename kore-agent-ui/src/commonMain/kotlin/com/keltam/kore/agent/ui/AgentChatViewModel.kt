package com.keltam.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.agent.KoreAgent
import com.keltam.kore.agent.KoreAgentMessage
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.speech.DictationController
import com.keltam.kore.speech.DictationUpdate
import com.keltam.kore.speech.KoreSpeech
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechRecognizer
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.VoiceModeController
import com.keltam.kore.speech.VoiceModeEnd
import com.keltam.kore.speech.VoiceModePhase
import com.keltam.kore.speech.requireLanguageTag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Conserva la sesión del agente en el ámbito del propietario que monta el chat.
 * Koin obtiene [config] si la app la registró. Cuando falta usa [AgentChatConfig].
 * Koin puede aportar [speechRecognizer]. Por defecto se usa [KoreSpeech.recognizer].
 * El dictado añade al final del borrador. Escribir durante el dictado solicita su final.
 * La captura se cancela al limpiar el propietario del ViewModel.
 * Cancel y Clear mantienen el turno ocupado hasta publicar el resultado de una herramienta
 * que ya empezó a modificar la app. Clear reinicia la conversación después.
 */
@KoreModel
public class AgentChatViewModel(
    savedStateHandle: SavedStateHandle,
    private val driver: KoreDriver,
    private val llm: LlmClient,
    config: AgentChatConfig?,
    speechRecognizer: SpeechRecognizer?,
) : KoreViewModel<AgentChatUiState, AgentChatUiIntent, UiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { AgentChatUiState() },
) {
    public constructor(
        savedStateHandle: SavedStateHandle,
        driver: KoreDriver,
        llm: LlmClient,
        config: AgentChatConfig?,
    ) : this(
        savedStateHandle = savedStateHandle,
        driver = driver,
        llm = llm,
        config = config,
        speechRecognizer = null,
    )

    private val settings = config ?: AgentChatConfig()
    private val sessionMutex = Mutex()
    private var agent = newSession()
    private var turn: Job? = null
    private var clearing = false
    private var turnId = 0L
    private var turnStart = 0
    private var approval: ApprovalWait? = null
    private val descriptions = mutableMapOf<Int, String>()

    private var captureGeneration = 0L
    private var dictationGeneration = 0L
    private var voiceModeGeneration = 0L

    private val recognizer = if (settings.voiceEnabled) speechRecognizer ?: KoreSpeech.recognizer() else null
    private val dictation = recognizer?.let { engine ->
        val onUpdate: (DictationUpdate) -> Unit = update@{ update ->
            if (dictationGeneration != captureGeneration) {
                return@update
            }
            val state = update.state
            setUiState {
                copy(
                    input = update.text ?: input,
                    voice = voice.copy(
                        dictating = state.isListening,
                        listening = state.isListening && !state.isPreparing && !state.isTranscribing,
                        preparing = state.isPreparing && !state.isTranscribing,
                        transcribing = state.isTranscribing,
                        partial = state.heard,
                        error = update.error ?: voice.error,
                    ),
                )
            }
        }
        val finalTimeout = settings.voiceFinalTimeout
        if (finalTimeout == null) {
            DictationController(
                speechRecognizer = engine,
                scope = viewModelScope,
                currentText = { uiState.input },
                onUpdate = onUpdate,
            )
        } else {
            DictationController(
                speechRecognizer = engine,
                scope = viewModelScope,
                currentText = { uiState.input },
                onUpdate = onUpdate,
                finalTimeout = finalTimeout,
            )
        }
    }

    private val voiceMode = recognizer?.let { engine ->
        VoiceModeController(
            speechRecognizer = engine,
            scope = viewModelScope,
            onUpdate = { update ->
                val phase = update.state.phase
                val failure = when (val end = update.ended) {
                    is VoiceModeEnd.Failed -> end.error
                    VoiceModeEnd.Idle -> SpeechError.NoSpeech
                    null -> update.retryError?.takeUnless {
                        it == SpeechError.NoSpeech && update.state.heard.isBlank()
                    }
                }
                setUiState {
                    copy(
                        voice = voice.copy(
                            mode = phase,
                            listening = phase == VoiceModePhase.Listening,
                            preparing = phase == VoiceModePhase.Preparing,
                            transcribing = phase == VoiceModePhase.Transcribing,
                            partial = update.state.heard,
                            error = when {
                                failure != null -> failure
                                phase == VoiceModePhase.Off || update.retryError == SpeechError.NoSpeech ||
                                    update.state.heard.isNotBlank() || update.utterance != null -> null
                                else -> voice.error
                            },
                        ),
                    )
                }
                if (voiceModeGeneration == captureGeneration) {
                    update.utterance?.let(block = ::sendVoiceUtterance)
                }
            },
            finalTimeout = settings.voiceFinalTimeout,
        )
    }

    init {
        recognizer?.let { engine ->
            setUiState { copy(voice = voice.copy(availability = engine.availability)) }
            viewModelScope.launch {
                engine.availabilityChanges.collect { availability ->
                    if (!availability.isAvailable) {
                        stopListening()
                    }
                    setUiState { copy(voice = voice.copy(availability = availability)) }
                }
            }
        }
    }

    @Action(AgentChatUiIntent.StartDictation::class)
    public fun startDictation() {
        if (!canStartListening() || dictation?.state?.isListening == true) {
            return
        }
        voiceMode?.stop()
        dictationGeneration = captureGeneration
        dictation?.start(languageTag = settings.voiceLanguageTag)
    }

    @Action(AgentChatUiIntent.StopDictation::class)
    public fun stopDictation() {
        dictation?.stop()
    }

    @Action(AgentChatUiIntent.CancelDictation::class)
    public fun cancelDictation() {
        // Al ocultar el chat, el final puede haberse descartado y la UI seguir mostrando el dictado.
        if (dictation?.state?.isListening != true && !uiState.voice.dictating) {
            return
        }
        dictationGeneration = captureGeneration
        dictation?.cancel()
    }

    @Action(AgentChatUiIntent.EnableVoiceMode::class)
    public fun enableVoiceMode() {
        if (!canStartListening() || voiceMode?.state?.isOn == true) {
            return
        }
        cancelDictation()
        voiceModeGeneration = captureGeneration
        voiceMode?.start(languageTag = settings.voiceLanguageTag)
    }

    @Action(AgentChatUiIntent.DisableVoiceMode::class)
    public fun disableVoiceMode() {
        voiceMode?.stop()
    }

    /** Invalida la captura al ocultar o desmontar el chat. Llámalo desde el hilo de UI. */
    public fun onChatHidden() {
        captureGeneration++
        execUiIntent(intent = AgentChatUiIntent.StopListening)
    }

    @Action(AgentChatUiIntent.StopListening::class)
    public fun stopListening() {
        cancelDictation()
        disableVoiceMode()
    }

    private fun canStartListening(): Boolean {
        if (recognizer == null || clearing || turn?.isCompleted == false) {
            return false
        }
        val availability = recognizer.availability
        val failure = when {
            availability is SpeechAvailability.Unavailable -> SpeechError.Unavailable(reason = availability.reason)
            runCatching { requireLanguageTag(languageTag = settings.voiceLanguageTag) }.isFailure ->
                SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported)
            else -> null
        }
        setUiState {
            copy(
                voice = voice.copy(
                    availability = availability,
                    error = failure,
                ),
            )
        }
        return failure == null
    }

    @Action(AgentChatUiIntent.UpdateInput::class)
    public fun updateInput(intent: AgentChatUiIntent.UpdateInput) {
        setUiState {
            copy(
                input = intent.text,
                voice = voice.copy(error = null),
            )
        }
        dictation?.onUserTyped()
    }

    @Action(AgentChatUiIntent.Send::class)
    public fun send() {
        setUiState { copy(voice = voice.copy(error = null)) }
        startTurn(
            text = uiState.input,
            fromDraft = true,
        )
    }

    private fun sendVoiceUtterance(text: String) {
        if (!startTurn(
                text = text,
                fromDraft = false,
            )
        ) {
            voiceMode?.resume()
        }
    }

    private fun startTurn(
        text: String,
        fromDraft: Boolean,
    ): Boolean {
        if (!sessionMutex.tryLock()) {
            return false
        }
        try {
            if (turn?.isCompleted == false || text.isBlank()) {
                return false
            }
            cancelDictation()
            voiceMode?.pause()
            val session = agent
            turnId++
            turnStart = session.messages.value.size
            turn = viewModelScope.launch(start = CoroutineStart.LAZY) {
                setUiState {
                    copy(
                        input = if (fromDraft &&
                            input == text
                        ) {
                            ""
                        } else {
                            input
                        },
                        error = null,
                        running = true,
                        thinking = true,
                    )
                }
                val observer = launch {
                    session.messages.collect {
                        project(
                            session = session,
                            messages = it,
                        )
                    }
                }
                try {
                    session.send(text = text)
                } finally {
                    observer.cancel()
                    project(
                        session = session,
                        messages = session.messages.value,
                        running = clearing,
                    )
                    if (!clearing) {
                        turn = null
                        if (viewModelScope.isActive && voiceModeGeneration == captureGeneration) {
                            voiceMode?.resume()
                        }
                    }
                }
            }
        } finally {
            sessionMutex.unlock()
        }
        turn?.start()
        return true
    }

    @Action(AgentChatUiIntent.Cancel::class)
    public suspend fun cancel() {
        stopListening()
        turn?.cancelAndJoin()
    }

    @Action(AgentChatUiIntent.Approve::class)
    public fun approve(intent: AgentChatUiIntent.Approve) {
        resolve(
            id = intent.id,
            allowed = true,
        )
    }

    @Action(AgentChatUiIntent.Reject::class)
    public fun reject(intent: AgentChatUiIntent.Reject) {
        resolve(
            id = intent.id,
            allowed = false,
        )
    }

    @Action(AgentChatUiIntent.Clear::class)
    public suspend fun clearConversation(): Unit = sessionMutex.withLock {
        clearing = true
        stopListening()
        try {
            turn?.cancelAndJoin()
            turn = null
            descriptions.clear()
            agent = newSession()
            setUiState(uiState = AgentChatUiState(voice = AgentChatVoiceState(availability = recognizer?.availability)))
        } finally {
            clearing = false
        }
    }

    private fun newSession() = KoreAgent(
        driver = driver,
        llm = llm,
        system = settings.systemPrompt,
        maxSteps = settings.maxSteps,
        beforeCall = ::beforeCall,
    )

    private suspend fun beforeCall(call: KoreAgentToolCall): Boolean {
        val session = agent
        val index = session.messages.value.lastIndex
        val description = driver.toolDescription(
            name = call.name,
            arguments = call.input,
        )
        descriptions[index] = description
        if (!settings.approvalPolicy.requiresApproval(call = call)) {
            return true
        }

        val id = AgentChatApprovalId(
            turn = turnId,
            call = index - turnStart,
        )
        val wait = ApprovalWait(
            id = id,
            result = CompletableDeferred(),
        )
        approval = wait
        project(
            session = session,
            messages = session.messages.value,
        )
        val approvalDescription = when (call.name) {
            "kore_dispatch", "kore_navigate" -> buildString {
                append(description)
                if (call.name == "kore_navigate") {
                    (call.input["type"] as? JsonPrimitive)?.let { append(" · ").append(it.content) }
                }
                (call.input["json"] as? JsonObject)?.forEach { (field, value) ->
                    append(" · ").append(field).append(": ").append(value)
                }
            }
            else -> description
        }
        setUiState {
            copy(
                pendingApproval = AgentChatApproval(
                    id = id,
                    call = call,
                    description = approvalDescription,
                ),
            )
        }
        return try {
            wait.result.await()
        } finally {
            wait.result.cancel()
            approval = null
            setUiState { copy(pendingApproval = null) }
        }
    }

    private fun resolve(
        id: AgentChatApprovalId,
        allowed: Boolean,
    ) {
        val wait = approval?.takeIf { it.id == id } ?: return
        wait.result.complete(value = allowed)
    }

    private fun project(
        session: KoreAgent,
        messages: List<KoreAgentMessage>,
        running: Boolean = true,
    ) {
        if (session !== agent) {
            return
        }
        val latest = messages.drop(n = turnStart)
        val items = messages.mapIndexedNotNull { index, message ->
            when (message) {
                is KoreAgentMessage.User -> AgentChatItem.User(text = message.text)
                is KoreAgentMessage.Assistant -> AgentChatItem.Assistant(text = message.text)
                is KoreAgentMessage.ToolCall -> AgentChatItem.Step(
                    call = message.call,
                    description = descriptions[index] ?: message.call.name,
                    status = message.status,
                )
                is KoreAgentMessage.ToolResult, is KoreAgentMessage.Error -> null
            }
        }
        setUiState {
            copy(
                items = items,
                running = running,
                thinking = running && latest.all { it is KoreAgentMessage.User },
                error = latest.filterIsInstance<KoreAgentMessage.Error>().lastOrNull()?.message,
            )
        }
    }

    private data class ApprovalWait(
        val id: AgentChatApprovalId,
        val result: CompletableDeferred<Boolean>,
    )
}
