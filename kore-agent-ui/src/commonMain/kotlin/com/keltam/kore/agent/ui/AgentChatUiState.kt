package com.keltam.kore.agent.ui

import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.VoiceModePhase

/** Chat state over the lifetime of its ViewModel. */
public data class AgentChatUiState(
    val items: List<AgentChatItem> = emptyList(),
    val input: String = "",
    val running: Boolean = false,
    val pendingApproval: AgentChatApproval? = null,
    val error: String? = null,
    val thinking: Boolean = false,
    val voice: AgentChatVoiceState = AgentChatVoiceState(),
) : UiState

/** Chat voice state. [availability] is null when the configuration disables voice. */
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

/** Visible conversation entries. */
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

/** Identifies a call even if the model reuses its ID in the same turn or a later one. */
public data class AgentChatApprovalId(
    val turn: Long,
    val call: Int,
)

/**
 * Confirmation request that chat controls can approve or reject by [id].
 * Depending on the tool, [description] includes the intent arguments or the route and its arguments.
 */
public data class AgentChatApproval(
    val id: AgentChatApprovalId,
    val call: KoreAgentToolCall,
    val description: String,
)

/** Chat actions independent of app routes. */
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

    /** Stops capture when the chat is hidden and preserves the conversation session. */
    public data object StopListening : AgentChatUiIntent
}
