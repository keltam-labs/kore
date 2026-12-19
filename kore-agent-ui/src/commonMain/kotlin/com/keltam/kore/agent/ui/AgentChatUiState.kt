package com.keltam.kore.agent.ui

import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.VoiceModePhase

/** Estado del chat durante la vida de su ViewModel. */
public data class AgentChatUiState(
    val items: List<AgentChatItem> = emptyList(),
    val input: String = "",
    val running: Boolean = false,
    val pendingApproval: AgentChatApproval? = null,
    val error: String? = null,
    val thinking: Boolean = false,
    val voice: AgentChatVoiceState = AgentChatVoiceState(),
) : UiState

/** Estado de voz del chat. [availability] es nula cuando la configuración apaga la voz. */
public data class AgentChatVoiceState(
    val availability: SpeechAvailability? = null,
    val dictating: Boolean = false,
    val mode: VoiceModePhase = VoiceModePhase.Off,
    val listening: Boolean = false,
    val preparing: Boolean = false,
    val transcribing: Boolean = false,
    val partial: String = "",
    val error: SpeechError? = null,
) {
    public val modeActive: Boolean get() = mode != VoiceModePhase.Off
}

/** Entradas visibles de la conversación. */
public sealed interface AgentChatItem {
    public data class User(
        val text: String,
    ) : AgentChatItem

    public data class Assistant(
        val text: String,
    ) : AgentChatItem

    public data class Step(
        val call: KoreAgentToolCall,
        val description: String,
        val status: KoreAgentToolStatus,
    ) : AgentChatItem
}

/** Identifica una llamada incluso si el modelo vuelve a usar su ID en el mismo turno o en otro. */
public data class AgentChatApprovalId(
    val turn: Long,
    val call: Int,
)

/**
 * Confirmación que los controles del chat pueden aprobar o rechazar por [id].
 * [description] incluye los argumentos del intent o la ruta y sus argumentos, según la herramienta.
 */
public data class AgentChatApproval(
    val id: AgentChatApprovalId,
    val call: KoreAgentToolCall,
    val description: String,
)

/** Acciones del chat, independientes de las rutas de la app. */
public sealed interface AgentChatUiIntent : UiIntent {
    public data class UpdateInput(
        val text: String,
    ) : AgentChatUiIntent

    public data object Send : AgentChatUiIntent

    public data object Cancel : AgentChatUiIntent

    public data class Approve(
        val id: AgentChatApprovalId,
    ) : AgentChatUiIntent

    public data class Reject(
        val id: AgentChatApprovalId,
    ) : AgentChatUiIntent

    public data object Clear : AgentChatUiIntent

    public data object StartDictation : AgentChatUiIntent

    public data object StopDictation : AgentChatUiIntent

    public data object CancelDictation : AgentChatUiIntent

    public data object EnableVoiceMode : AgentChatUiIntent

    public data object DisableVoiceMode : AgentChatUiIntent

    /** Cierra la captura al ocultar el chat y conserva su sesión de conversación. */
    public data object StopListening : AgentChatUiIntent
}
