package com.gucodero.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.gucodero.kore.agent.KoreAgentToolStatus

/** Piezas reutilizables del chat hechas con Compose Foundation. */
public object AgentChatDefaults {
    /** Título de la conversación. */
    @Composable
    public fun Header(style: AgentChatStyle = AgentChatStyle.system(), strings: AgentChatStrings = AgentChatStrings()) {
        BasicText(strings.title, Modifier.semantics { heading() }, style.title.copy(color = style.text))
    }

    /** Historial desplazable y estados del turno, con confirmación al final. */
    @Composable
    public fun Messages(
        state: AgentChatUiState,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
        userMessage: @Composable (AgentChatItem.User) -> Unit = { UserMessage(it, style) },
        assistantMessage: @Composable (AgentChatItem.Assistant) -> Unit = { AssistantMessage(it, style) },
        toolCall: @Composable (AgentChatItem.Step) -> Unit = { ToolCall(it, style, strings) },
        approval: @Composable (AgentChatApproval) -> Unit,
        empty: @Composable () -> Unit = { Empty(style, strings) },
    ) {
        History(state, style, strings, userMessage, assistantMessage, toolCall, empty, approval)
    }

    @Composable
    internal fun History(
        state: AgentChatUiState,
        style: AgentChatStyle,
        strings: AgentChatStrings,
        userMessage: @Composable (AgentChatItem.User) -> Unit,
        assistantMessage: @Composable (AgentChatItem.Assistant) -> Unit,
        toolCall: @Composable (AgentChatItem.Step) -> Unit,
        empty: @Composable () -> Unit,
        approval: (@Composable (AgentChatApproval) -> Unit)? = null,
    ) {
        val showEmpty = state.items.isEmpty() && !state.running && state.error == null
        val list = rememberLazyListState()
        LaunchedEffect(state.items.size, state.thinking, state.error, state.pendingApproval?.id) {
            val tail = list.layoutInfo.totalItemsCount - 1
            if (tail >= 0) list.scrollToItem(tail)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(style.gap),
        ) {
            if (showEmpty) item(key = "empty") { empty() }
            items(state.items) { entry ->
                when (entry) {
                    is AgentChatItem.User -> userMessage(entry)
                    is AgentChatItem.Assistant -> assistantMessage(entry)
                    is AgentChatItem.Step -> toolCall(entry)
                }
            }
            if (state.thinking) item(key = "waiting") { Waiting(style, strings) }
            state.error?.let { message -> item(key = "error") { Error(message, style, strings) } }
            if (approval != null) {
                state.pendingApproval?.let { request -> item(key = "approval") { approval(request) } }
            }
        }
    }

    /** Mensaje del usuario, alineado al final según la dirección de lectura. */
    @Composable
    public fun UserMessage(item: AgentChatItem.User, style: AgentChatStyle = AgentChatStyle.system()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            BasicText(
                item.text,
                Modifier.clip(style.controlShape).background(style.accent).padding(style.gap),
                style.body.copy(color = style.onAccent),
            )
        }
    }

    /**
     * Renderiza párrafos, títulos, listas planas, cercas de código, código en línea, cursiva y
     * negrita. Los delimitadores de énfasis deben tocar el texto. Una cerca abierta conserva
     * todas sus líneas como código, incluida la apertura. Los enlaces y el HTML son texto.
     */
    @Composable
    public fun AssistantMessage(item: AgentChatItem.Assistant, style: AgentChatStyle = AgentChatStyle.system()) {
        AgentChatMarkdown(item.text, style)
    }

    /** Descripción de la herramienta y estado actual de su ejecución. */
    @Composable
    public fun ToolCall(
        item: AgentChatItem.Step,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        val status = when (item.status) {
            KoreAgentToolStatus.Pending -> strings.pending
            KoreAgentToolStatus.Running -> strings.running
            KoreAgentToolStatus.Succeeded -> strings.succeeded
            KoreAgentToolStatus.Failed -> strings.failed
            KoreAgentToolStatus.Denied -> strings.denied
            KoreAgentToolStatus.Cancelled -> strings.cancelled
        }
        Column(Modifier.fillMaxWidth().clip(style.controlShape).background(style.container).padding(style.gap)) {
            BasicText(item.description, style = style.body.copy(color = style.text))
            BasicText(
                status,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style.body.copy(color = style.secondaryText),
            )
        }
    }

    /** Describe la acción que espera confirmación y responde con el identificador de la solicitud. */
    @Composable
    public fun Approval(
        approval: AgentChatApproval,
        onIntent: (AgentChatUiIntent) -> Unit,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
            val compact = maxHeight < 132.dp || maxWidth < 200.dp
            val icons = maxWidth < 200.dp
            val buttonStyle = if (compact) style.copy(controlSize = minOf(style.controlSize, 36.dp)) else style
            val actions: @Composable () -> Unit = {
                ChatButton(
                    if (icons) "✓" else strings.approve,
                    buttonStyle,
                    description = if (icons) strings.approve else null,
                ) { onIntent(AgentChatUiIntent.Approve(approval.id)) }
                ChatButton(
                    if (icons) "×" else strings.reject,
                    buttonStyle,
                    description = if (icons) strings.reject else null,
                ) { onIntent(AgentChatUiIntent.Reject(approval.id)) }
            }
            if (compact) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        approval.description,
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        style.body.copy(color = style.text),
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(minOf(style.gap, 4.dp)),
                        content = { actions() },
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().border(1.dp, style.accent, style.controlShape).padding(style.gap),
                    verticalArrangement = Arrangement.spacedBy(style.gap),
                ) {
                    BasicText(strings.approval, Modifier.semantics { heading() }, style.title.copy(color = style.text))
                    BasicText(
                        approval.description,
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        style.body.copy(color = style.text),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(style.gap)) { actions() }
                }
            }
        }
    }

    /** Entrada multilínea. Enter envía y Shift+Enter conserva el salto de línea. */
    @Composable
    public fun Input(
        state: AgentChatUiState,
        onIntent: (AgentChatUiIntent) -> Unit,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        val canSend = !state.running && state.input.isNotBlank()
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 200.dp
            val short = maxHeight < 56.dp
            val compactButtonWidth = minOf(40.dp, maxWidth / 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = state.input,
                    onValueChange = { onIntent(AgentChatUiIntent.UpdateInput(it)) },
                    enabled = !state.running,
                    maxLines = if (short) 1 else 4,
                    interactionSource = interaction,
                    textStyle = style.body.copy(color = style.text),
                    cursorBrush = SolidColor(style.accent),
                    modifier = Modifier.weight(1f)
                        .semantics { contentDescription = strings.input }
                        .onPreviewKeyEvent { event ->
                            val sendKey = (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
                            if (sendKey && event.type == KeyEventType.KeyDown && canSend) onIntent(AgentChatUiIntent.Send)
                            sendKey
                        },
                    decorationBox = { editor ->
                        Box(
                            Modifier.heightIn(min = style.controlSize).clip(style.controlShape).background(style.container)
                                .border(if (focused) 2.dp else 0.dp, if (focused) style.accent else style.container, style.controlShape)
                                .padding(horizontal = style.gap, vertical = if (short) minOf(4.dp, style.gap) else style.gap),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (state.input.isEmpty()) BasicText(strings.input, style = style.body.copy(color = style.secondaryText))
                            editor()
                        }
                    },
                )
                // Reserva para el control de voz de la fase 6.
                if (!compact) Spacer(Modifier.width(style.controlSize))
                val label = if (state.running) strings.cancel else strings.send
                ChatButton(
                    if (compact) (if (state.running) "×" else "↑") else label,
                    style,
                    modifier = if (compact) Modifier.width(compactButtonWidth) else Modifier,
                    description = if (compact) label else null,
                    enabled = state.running || canSend,
                ) { onIntent(if (state.running) AgentChatUiIntent.Cancel else AgentChatUiIntent.Send) }
            }
        }
    }

    /** Estado de una conversación nueva. */
    @Composable
    public fun Empty(style: AgentChatStyle = AgentChatStyle.system(), strings: AgentChatStrings = AgentChatStrings()) {
        BasicText(strings.empty, style = style.body.copy(color = style.secondaryText))
    }

    /** Aviso de espera anunciado a las tecnologías de asistencia. */
    @Composable
    public fun Waiting(style: AgentChatStyle = AgentChatStyle.system(), strings: AgentChatStrings = AgentChatStrings()) {
        BasicText(
            strings.waiting, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style.body.copy(color = style.secondaryText),
        )
    }

    /** Error del turno con su descripción. */
    @Composable
    public fun Error(message: String, style: AgentChatStyle = AgentChatStyle.system(), strings: AgentChatStrings = AgentChatStrings()) {
        BasicText(
            "${strings.error} · $message",
            Modifier.semantics {
                error(message)
                liveRegion = LiveRegionMode.Polite
            },
            style.body.copy(color = style.error),
        )
    }
}

@Composable
internal fun ChatButton(
    label: String,
    style: AgentChatStyle,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val background = if (enabled) style.accent else style.container
    Box(
        modifier.widthIn(min = style.controlSize).heightIn(min = style.controlSize)
            .clip(style.controlShape).background(background)
            .border(if (focused) 2.dp else 0.dp, if (focused) style.onAccent else background, style.controlShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description })
            .padding(horizontal = style.gap),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = style.body.copy(color = if (enabled) style.onAccent else style.secondaryText))
    }
}
