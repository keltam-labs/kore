package com.gucodero.kore.agent.ui

import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.agent.KoreAgentToolCall
import com.gucodero.kore.agent.KoreAgentToolStatus

/** Estado del chat durante la vida de su ViewModel. */
public data class AgentChatUiState(
    val items: List<AgentChatItem> = emptyList(),
    val input: String = "",
    val running: Boolean = false,
    val pendingApproval: AgentChatApproval? = null,
    val error: String? = null,
    val thinking: Boolean = false,
) : UiState

/** Entradas visibles de la conversación. */
public sealed interface AgentChatItem {
    public data class User(val text: String) : AgentChatItem
    public data class Assistant(val text: String) : AgentChatItem
    public data class Step(val call: KoreAgentToolCall, val description: String, val status: KoreAgentToolStatus) : AgentChatItem
}

/** Identifica una llamada incluso si el modelo vuelve a usar su ID en el mismo turno o en otro. */
public data class AgentChatApprovalId(val turn: Long, val call: Int)

/** Confirmación que los controles del chat pueden aprobar o rechazar por [id]. */
public data class AgentChatApproval(
    val id: AgentChatApprovalId,
    val call: KoreAgentToolCall,
    val description: String,
)

/** Acciones del chat, independientes de las rutas de la app. */
public sealed interface AgentChatUiIntent : UiIntent {
    public data class UpdateInput(val text: String) : AgentChatUiIntent
    public data object Send : AgentChatUiIntent
    public data object Cancel : AgentChatUiIntent
    public data class Approve(val id: AgentChatApprovalId) : AgentChatUiIntent
    public data class Reject(val id: AgentChatApprovalId) : AgentChatUiIntent
    public data object Clear : AgentChatUiIntent
}
