package com.gucodero.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.agent.KoreAgent
import com.gucodero.kore.agent.KoreAgentMessage
import com.gucodero.kore.agent.KoreAgentToolCall
import com.gucodero.kore.agent.LlmClient
import com.gucodero.kore.driver.KoreDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Conserva la sesión del agente en el ámbito del propietario que monta el chat.
 * Koin obtiene [config] si la app la registró. Cuando falta usa [AgentChatConfig].
 * Cancel y Clear mantienen el turno ocupado hasta publicar el resultado de una herramienta
 * que ya empezó a modificar la app. Clear reinicia la conversación después.
 */
@KoreModel
public class AgentChatViewModel(
    savedStateHandle: SavedStateHandle,
    private val driver: KoreDriver,
    private val llm: LlmClient,
    config: AgentChatConfig?,
) : KoreViewModel<AgentChatUiState, AgentChatUiIntent, UiEffect>(savedStateHandle, { AgentChatUiState() }) {
    private val settings = config ?: AgentChatConfig()
    private val sessionMutex = Mutex()
    private var agent = newSession()
    private var turn: Job? = null
    private var clearing = false
    private var turnId = 0L
    private var turnStart = 0
    private var approval: ApprovalWait? = null
    private val descriptions = mutableMapOf<Int, String>()

    @Action(AgentChatUiIntent.UpdateInput::class)
    public fun updateInput(intent: AgentChatUiIntent.UpdateInput) {
        setUiState { copy(input = intent.text) }
    }

    @Action(AgentChatUiIntent.Send::class)
    public fun send() {
        if (!sessionMutex.tryLock()) return
        try {
            if (turn?.isCompleted == false || uiState.input.isBlank()) return
            val text = uiState.input
            val session = agent
            turnId++
            turnStart = session.messages.value.size
            turn = viewModelScope.launch {
                setUiState {
                    copy(input = if (input == text) "" else input, error = null, running = true, thinking = true)
                }
                val observer = launch { session.messages.collect { project(session, it) } }
                try {
                    session.send(text)
                } finally {
                    observer.cancel()
                    project(session, session.messages.value, running = clearing)
                }
            }
        } finally {
            sessionMutex.unlock()
        }
    }

    @Action(AgentChatUiIntent.Cancel::class)
    public suspend fun cancel() {
        turn?.cancelAndJoin()
    }

    @Action(AgentChatUiIntent.Approve::class)
    public fun approve(intent: AgentChatUiIntent.Approve) {
        resolve(intent.id, allowed = true)
    }

    @Action(AgentChatUiIntent.Reject::class)
    public fun reject(intent: AgentChatUiIntent.Reject) {
        resolve(intent.id, allowed = false)
    }

    @Action(AgentChatUiIntent.Clear::class)
    public suspend fun clearConversation(): Unit = sessionMutex.withLock {
        clearing = true
        try {
            turn?.cancelAndJoin()
            turn = null
            descriptions.clear()
            agent = newSession()
            setUiState(AgentChatUiState())
        } finally {
            clearing = false
        }
    }

    private fun newSession() = KoreAgent(driver, llm, settings.systemPrompt, settings.maxSteps, ::beforeCall)

    private suspend fun beforeCall(call: KoreAgentToolCall): Boolean {
        val session = agent
        val index = session.messages.value.lastIndex
        val description = driver.toolDescription(call.name, call.input)
        descriptions[index] = description
        if (!settings.approvalPolicy.requiresApproval(call)) return true

        val id = AgentChatApprovalId(turnId, index - turnStart)
        val wait = ApprovalWait(id, CompletableDeferred())
        approval = wait
        project(session, session.messages.value)
        setUiState { copy(pendingApproval = AgentChatApproval(id, call, description)) }
        return try {
            wait.result.await()
        } finally {
            wait.result.cancel()
            approval = null
            setUiState { copy(pendingApproval = null) }
        }
    }

    private fun resolve(id: AgentChatApprovalId, allowed: Boolean) {
        val wait = approval?.takeIf { it.id == id } ?: return
        wait.result.complete(allowed)
    }

    private fun project(session: KoreAgent, messages: List<KoreAgentMessage>, running: Boolean = true) {
        if (session !== agent) return
        val latest = messages.drop(turnStart)
        val items = messages.mapIndexedNotNull { index, message ->
            when (message) {
                is KoreAgentMessage.User -> AgentChatItem.User(message.text)
                is KoreAgentMessage.Assistant -> AgentChatItem.Assistant(message.text)
                is KoreAgentMessage.ToolCall -> AgentChatItem.Step(
                    message.call, descriptions[index] ?: message.call.name, message.status,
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

    private data class ApprovalWait(val id: AgentChatApprovalId, val result: CompletableDeferred<Boolean>)
}
