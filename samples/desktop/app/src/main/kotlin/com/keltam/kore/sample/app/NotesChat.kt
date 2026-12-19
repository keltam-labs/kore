package com.keltam.kore.sample.app

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.ui.AgentChat
import com.keltam.kore.agent.ui.AgentChatConfig
import com.keltam.kore.agent.ui.AgentChatItem
import com.keltam.kore.agent.ui.AgentChatScaffold
import com.keltam.kore.agent.ui.AgentChatStyle
import com.keltam.kore.agent.ui.AgentChatUiIntent
import com.keltam.kore.agent.ui.AgentChatViewModel
import com.keltam.kore.agent.ui.agentChatViewModel
import com.keltam.kore.agent.ui.rememberAgentChatOwner

/** Burbuja montada junto al host con la configuración de la app. */
@Composable
internal fun NotesChat(config: AgentChatConfig) = AgentChat(config = config)

/** Los componentes de Kore con los colores y la cabecera de la app. */
@Composable
internal fun BoxScope.StyledNotesChat(
    model: AgentChatViewModel = agentChatViewModel(owner = rememberAgentChatOwner()),
) {
    val state by model.uiStateFlow.collectAsState()
    DisposableEffect(key1 = model) {
        onDispose { model.execUiIntent(intent = AgentChatUiIntent.StopListening) }
    }
    val colors = MaterialTheme.colorScheme
    AgentChatScaffold(
        state = state,
        onIntent = model::execUiIntent,
        modifier = Modifier
            .align(alignment = Alignment.CenterEnd)
            .widthIn(max = 360.dp)
            .fillMaxSize(),
        style = AgentChatStyle.system().copy(
            accent = colors.primary,
            onAccent = colors.onPrimary,
            surface = colors.surface,
            text = colors.onSurface,
        ),
        header = {
            Text(
                text = "Asistente de Notas",
                style = MaterialTheme.typography.titleLarge,
            )
        },
    )
}

/** Una interfaz de texto con componentes propios y la sesión de Kore. */
@Composable
internal fun BoxScope.CustomNotesChat(
    model: AgentChatViewModel = agentChatViewModel(owner = rememberAgentChatOwner()),
) {
    val state by model.uiStateFlow.collectAsState()
    Surface(
        modifier = Modifier
            .align(alignment = Alignment.CenterEnd)
            .widthIn(max = 360.dp)
            .fillMaxSize(),
    ) {
        Column(modifier = Modifier.padding(all = 16.dp)) {
            Text(
                text = "Asistente de Notas",
                style = MaterialTheme.typography.titleLarge,
            )
            LazyColumn(modifier = Modifier.weight(weight = 1f)) {
                items(items = state.items) { item ->
                    Text(
                        text = when (item) {
                            is AgentChatItem.User -> "Tú · ${item.text}"
                            is AgentChatItem.Assistant -> item.text
                            is AgentChatItem.Step -> item.description
                        },
                    )
                }
            }
            if (state.thinking) {
                Text(text = "Pensando…")
            }
            state.error?.let {
                Text(text = it)
            }
            state.pendingApproval?.let { request ->
                Text(text = request.description)
                Row {
                    Button(onClick = { model.execUiIntent(intent = AgentChatUiIntent.Approve(id = request.id)) }) {
                        Text(text = "Aprobar")
                    }
                    Button(onClick = { model.execUiIntent(intent = AgentChatUiIntent.Reject(id = request.id)) }) {
                        Text(text = "Rechazar")
                    }
                }
            }
            OutlinedTextField(
                value = state.input,
                onValueChange = { model.execUiIntent(intent = AgentChatUiIntent.UpdateInput(text = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(text = "Mensaje")
                },
            )
            if (state.running) {
                Button(onClick = { model.execUiIntent(intent = AgentChatUiIntent.Cancel) }) {
                    Text(text = "Cancelar")
                }
            } else {
                Button(
                    onClick = { model.execUiIntent(intent = AgentChatUiIntent.Send) },
                    enabled = state.input.isNotBlank(),
                ) {
                    Text(text = "Enviar")
                }
            }
        }
    }
}
