package com.gucodero.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * Presenta el estado del chat y emite intents. Los slots de mensajes pueden sustituirse
 * individualmente o en conjunto mediante [messages]. [approval] se presenta junto a la entrada
 * para conservar las acciones visibles aunque el historial no tenga altura. La cabecera se oculta
 * cuando el alto disponible es menor que 160 dp.
 */
@Composable
public fun AgentChatScaffold(
    state: AgentChatUiState,
    onIntent: (AgentChatUiIntent) -> Unit,
    modifier: Modifier = Modifier,
    style: AgentChatStyle = AgentChatStyle.system(),
    strings: AgentChatStrings = AgentChatStrings(),
    header: @Composable () -> Unit = { AgentChatDefaults.Header(style, strings) },
    userMessage: @Composable (AgentChatItem.User) -> Unit = { AgentChatDefaults.UserMessage(it, style) },
    assistantMessage: @Composable (AgentChatItem.Assistant) -> Unit = { AgentChatDefaults.AssistantMessage(it, style) },
    toolCall: @Composable (AgentChatItem.Step) -> Unit = { AgentChatDefaults.ToolCall(it, style, strings) },
    approval: @Composable (AgentChatApproval) -> Unit = { AgentChatDefaults.Approval(it, onIntent, style, strings) },
    input: @Composable (AgentChatUiState) -> Unit = { AgentChatDefaults.Input(it, onIntent, style, strings) },
    empty: @Composable () -> Unit = { AgentChatDefaults.Empty(style, strings) },
    messages: @Composable (AgentChatUiState) -> Unit = {
        AgentChatDefaults.History(
            it, style, strings, userMessage, assistantMessage, toolCall, empty,
        )
    },
) {
    BoxWithConstraints(modifier.clip(style.shape).background(style.surface)) {
        val compact = maxHeight < 160.dp
        val padding = if (compact) minOf(style.padding, 4.dp) else style.padding
        val actionHeight = maxOf(0.dp, (maxHeight - padding * 2) / 2)
        val inputHeight = if (state.pendingApproval == null) maxHeight else actionHeight
        Column(Modifier.padding(padding)) {
            if (!compact) {
                header()
                Spacer(Modifier.height(style.gap))
            }
            val historyGap = if (compact) 0.dp else style.gap
            Box(Modifier.weight(1f).padding(bottom = historyGap)) { messages(state) }
            state.pendingApproval?.let { request ->
                Box(Modifier.heightIn(max = actionHeight)) { approval(request) }
                if (!compact) Spacer(Modifier.height(style.gap))
            }
            Box(Modifier.heightIn(max = inputHeight)) {
                input(state)
            }
        }
    }
}
