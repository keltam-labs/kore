package com.keltam.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
 * cuando el alto disponible es menor que 160 dp. El historial requiere un alto acotado.
 */
@Composable
public fun AgentChatScaffold(
    state: AgentChatUiState,
    onIntent: (AgentChatUiIntent) -> Unit,
    modifier: Modifier = Modifier,
    style: AgentChatStyle = AgentChatStyle.system(),
    strings: AgentChatStrings = AgentChatStrings(),
    header: @Composable () -> Unit = {
        AgentChatDefaults.Header(
            style = style,
            strings = strings,
        )
    },
    userMessage: @Composable (AgentChatItem.User) -> Unit = {
        AgentChatDefaults.UserMessage(
            item = it,
            style = style,
        )
    },
    assistantMessage: @Composable (
        AgentChatItem.Assistant,
    ) -> Unit = {
        AgentChatDefaults.AssistantMessage(
            item = it,
            style = style,
        )
    },
    toolCall: @Composable (
        AgentChatItem.Step,
    ) -> Unit = {
        AgentChatDefaults.ToolCall(
            item = it,
            style = style,
            strings = strings,
        )
    },
    approval: @Composable (
        AgentChatApproval,
    ) -> Unit = {
        AgentChatDefaults.Approval(
            approval = it,
            onIntent = onIntent,
            style = style,
            strings = strings,
        )
    },
    input: @Composable (
        AgentChatUiState,
    ) -> Unit = {
        AgentChatDefaults.Input(
            state = it,
            onIntent = onIntent,
            style = style,
            strings = strings,
        )
    },
    empty: @Composable () -> Unit = {
        AgentChatDefaults.Empty(
            style = style,
            strings = strings,
        )
    },
    messages: @Composable (AgentChatUiState) -> Unit = {
        AgentChatDefaults.History(
            state = it,
            style = style,
            strings = strings,
            userMessage = userMessage,
            assistantMessage = assistantMessage,
            toolCall = toolCall,
            empty = empty,
        )
    },
) {
    BoxWithConstraints(
        modifier = modifier
            .clip(shape = style.shape)
            .background(color = style.surface),
    ) {
        val compact = maxHeight < 160.dp
        val padding = if (compact) {
            minOf(
                a = style.padding,
                b = 4.dp,
            )
        } else {
            style.padding
        }
        Column(modifier = Modifier.padding(all = padding)) {
            if (!compact) {
                header()
                Spacer(modifier = Modifier.height(height = style.gap))
            }
            BoxWithConstraints {
                val request = state.pendingApproval
                val historyGap = if (compact) 0.dp else style.gap
                val approvalGap = if (compact || request == null) 0.dp else style.gap
                val available = (maxHeight - historyGap - approvalGap).coerceAtLeast(minimumValue = 0.dp)
                val inputHeight = if (request == null) {
                    available
                } else {
                    // En el modo compacto se conserva el reparto que deja sitio a ambas acciones.
                    val minimum = if (compact) {
                        minOf(
                            a = style.controlSize,
                            b = available / 2,
                        )
                    } else {
                        style.controlSize
                    }
                    maxOf(
                        a = available / 2,
                        b = minimum,
                    ).coerceAtMost(maximumValue = available)
                }
                Column {
                    Box(modifier = Modifier.weight(weight = 1f)) { messages(state) }
                    Spacer(modifier = Modifier.height(height = historyGap))
                    if (request != null) {
                        Box(modifier = Modifier.heightIn(max = available - inputHeight)) { approval(request) }
                        Spacer(modifier = Modifier.height(height = approvalGap))
                    }
                    Box(modifier = Modifier.heightIn(max = inputHeight)) { input(state) }
                }
            }
        }
    }
}
