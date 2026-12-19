package com.keltam.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechUnavailableReason

/** Piezas reutilizables del chat hechas con Compose Foundation. */
public object AgentChatDefaults {
    /** Título de la conversación. */
    @Composable
    public fun Header(
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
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
        val approvalId = if (approval != null) state.pendingApproval?.id else null
        val itemCount = state.items.size + (if (state.thinking) 1 else 0) +
            (if (state.error != null) 1 else 0) + (if (approvalId != null) 1 else 0)
        val tail = itemCount + (if (showEmpty) 1 else 0) - 1
        // Captura la posición antes de que LazyColumn mida los elementos nuevos.
        val followTail = remember(list, state.items.size, state.thinking, state.error, approvalId) {
            Snapshot.withoutReadObservation {
                val layout = list.layoutInfo
                val lastVisible = layout.visibleItemsInfo.lastOrNull()
                layout.totalItemsCount == 0 ||
                    (lastVisible != null && lastVisible.index >= layout.totalItemsCount - 2)
            }
        }
        LaunchedEffect(state.items.size, state.thinking, state.error, approvalId) {
            if (followTail && tail >= 0) {
                list.scrollToItem(tail)
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            verticalArrangement = Arrangement.spacedBy(style.gap),
        ) {
            if (showEmpty) {
                item(key = "empty") { empty() }
            }
            items(state.items) { entry ->
                when (entry) {
                    is AgentChatItem.User -> userMessage(entry)
                    is AgentChatItem.Assistant -> assistantMessage(entry)
                    is AgentChatItem.Step -> toolCall(entry)
                }
            }
            if (state.thinking) {
                item(key = "waiting") {
                    Waiting(style, strings)
                }
            }
            state.error?.let { message ->
                item(key = "error") {
                    Error(message, style, strings)
                }
            }
            if (approval != null) {
                state.pendingApproval?.let { request -> item(key = "approval") { approval(request) } }
            }
        }
    }

    /** Mensaje del usuario, alineado al final según la dirección de lectura. */
    @Composable
    public fun UserMessage(
        item: AgentChatItem.User,
        style: AgentChatStyle = AgentChatStyle.system(),
    ) {
        Box(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            BasicText(
                item.text,
                Modifier
                    .clip(style.controlShape)
                    .background(style.accent)
                    .padding(style.gap),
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
    public fun AssistantMessage(
        item: AgentChatItem.Assistant,
        style: AgentChatStyle = AgentChatStyle.system(),
    ) {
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
        Column(
            Modifier
                .fillMaxWidth()
                .clip(style.controlShape)
                .background(style.container)
                .padding(style.gap),
        ) {
            BasicText(
                item.description,
                style = style.body.copy(color = style.text),
            )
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
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            val available = maxHeight
            val icons = maxWidth < 200.dp
            val compact = available < 132.dp || icons
            val buttonStyle = if (compact) {
                style.copy(
                    controlSize = minOf(style.controlSize, 36.dp),
                    gap = minOf(style.gap, 4.dp),
                )
            } else {
                style
            }
            var viewport by remember { mutableStateOf(IntSize.Zero) }
            var firstLineHeight by remember { mutableStateOf(0f) }
            // El texto desplazable puede medirse aunque su ventana no deje ver una línea.
            val canApprove = approval.description.isNotBlank() && viewport.width > 0 &&
                firstLineHeight > 0f && firstLineHeight <= viewport.height
            val description: @Composable (Modifier) -> Unit = { modifier ->
                BasicText(
                    approval.description,
                    modifier
                        .onSizeChanged { viewport = it }
                        .verticalScroll(rememberScrollState()),
                    style.body.copy(color = style.text),
                    onTextLayout = { firstLineHeight = if (it.lineCount > 0) it.getLineBottom(0) else 0f },
                )
            }
            val approve: @Composable (Modifier) -> Unit = { modifier ->
                ChatButton(
                    if (icons) "✓" else strings.approve,
                    buttonStyle,
                    modifier,
                    description = if (icons) strings.approve else null,
                    enabled = canApprove,
                ) { onIntent(AgentChatUiIntent.Approve(approval.id)) }
            }
            val reject: @Composable (Modifier) -> Unit = { modifier ->
                ChatButton(
                    if (icons) "×" else strings.reject,
                    buttonStyle,
                    modifier,
                    description = if (icons) strings.reject else null,
                ) { onIntent(AgentChatUiIntent.Reject(approval.id)) }
            }
            if (icons) {
                Column(Modifier.fillMaxWidth()) {
                    description(
                        Modifier
                            .weight(
                                1f,
                                fill = false,
                            )
                            .fillMaxWidth(),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = available / 2),
                        horizontalArrangement = Arrangement.spacedBy(buttonStyle.gap),
                    ) {
                        approve(Modifier.weight(1f))
                        reject(Modifier.weight(1f))
                    }
                }
            } else if (compact) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    description(Modifier.weight(1f))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(buttonStyle.gap),
                    ) {
                        approve(Modifier)
                        reject(Modifier)
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, style.accent, style.controlShape)
                        .padding(style.gap),
                    verticalArrangement = Arrangement.spacedBy(style.gap),
                ) {
                    BasicText(strings.approval, Modifier.semantics { heading() }, style.title.copy(color = style.text))
                    description(
                        Modifier.weight(
                            1f,
                            fill = false,
                        ),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(style.gap)) {
                        approve(Modifier)
                        reject(Modifier)
                    }
                }
            }
        }
    }

    /**
     * En el teclado físico, Enter envía y Shift+Enter inserta un salto de línea.
     * El teclado en pantalla ofrece la acción Enviar.
     */
    @Composable
    public fun Input(
        state: AgentChatUiState,
        onIntent: (AgentChatUiIntent) -> Unit,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        val canSend = !state.running && state.input.isNotBlank()
        val interaction = remember {
            MutableInteractionSource()
        }
        val focused by interaction.collectIsFocusedAsState()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = maxHeight
            val compact = maxWidth < 200.dp
            val short = available < 56.dp
            val voice = state.voice
            val showVoice = voice.availability?.isAvailable == true
            val compactButtonWidth = minOf(40.dp, maxWidth / (if (showVoice) 5 else 3))
            val controls = if (available < style.controlSize || compact) {
                style.copy(
                    controlSize = minOf(style.controlSize, 36.dp),
                    gap = minOf(style.gap, 4.dp),
                )
            } else {
                style
            }
            val status = when {
                voice.preparing -> strings.voicePreparing
                voice.transcribing -> strings.voiceTranscribing
                voice.listening -> strings.voiceListening
                voice.modeActive -> strings.voicePaused
                else -> ""
            }
            val failure = strings.voiceError(voice)
            val notice = failure ?: listOf(status, voice.partial).filter { it.isNotBlank() }.joinToString(" · ")
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = state.input,
                        onValueChange = { onIntent(AgentChatUiIntent.UpdateInput(it)) },
                        enabled = !state.running,
                        maxLines = if (short) 1 else 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (canSend) {
                                onIntent(AgentChatUiIntent.Send)
                            }
                        }),
                        interactionSource = interaction,
                        textStyle = style.body.copy(color = style.text),
                        cursorBrush = SolidColor(style.accent),
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = strings.input }
                            .onPreviewKeyEvent { event ->
                                val sendKey = (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                    !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed &&
                                    !event.isMetaPressed
                                if (sendKey && event.type == KeyEventType.KeyDown &&
                                    canSend
                                ) {
                                    onIntent(AgentChatUiIntent.Send)
                                }
                                sendKey
                            },
                        decorationBox = { editor ->
                            Box(
                                Modifier
                                    .heightIn(min = controls.controlSize)
                                    .clip(style.controlShape)
                                    .background(style.container)
                                    .border(
                                        if (focused) 2.dp else 0.dp,
                                        if (focused) style.accent else style.container,
                                        style.controlShape,
                                    )
                                    .padding(
                                        horizontal = style.gap,
                                        vertical = if (short) minOf(4.dp, style.gap) else style.gap,
                                    ),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (state.input.isEmpty()) {
                                    Box(Modifier.clearAndSetSemantics {}) {
                                        BasicText(
                                            strings.input,
                                            style = style.body.copy(color = style.secondaryText),
                                        )
                                    }
                                }
                                editor()
                            }
                        },
                    )
                    if (showVoice) {
                        val voiceButton = Modifier.width(if (compact) compactButtonWidth else controls.controlSize)
                        ChatButton(
                            if (voice.dictating) "■" else "🎙",
                            controls,
                            voiceButton,
                            description = if (voice.dictating) strings.stopDictation else strings.startDictation,
                            enabled = !state.running,
                        ) {
                            val intent = if (voice.dictating) {
                                AgentChatUiIntent.StopDictation
                            } else {
                                AgentChatUiIntent.StartDictation
                            }
                            onIntent(intent)
                        }
                        ChatButton(
                            if (voice.modeActive) "■" else "◉",
                            controls,
                            voiceButton,
                            description = if (voice.modeActive) strings.disableVoiceMode else strings.enableVoiceMode,
                            enabled = !state.running || voice.modeActive,
                        ) {
                            val intent = if (voice.modeActive) {
                                AgentChatUiIntent.DisableVoiceMode
                            } else {
                                AgentChatUiIntent.EnableVoiceMode
                            }
                            onIntent(intent)
                        }
                    }
                    val label = if (state.running) strings.cancel else strings.send
                    ChatButton(
                        if (compact) (if (state.running) "×" else "↑") else label,
                        controls,
                        modifier = if (compact) Modifier.width(compactButtonWidth) else Modifier,
                        description = if (compact) label else null,
                        enabled = state.running || canSend,
                    ) { onIntent(if (state.running) AgentChatUiIntent.Cancel else AgentChatUiIntent.Send) }
                }
                if (!short && notice.isNotEmpty()) {
                    BasicText(
                        notice,
                        Modifier.semantics {
                            if (failure != null) {
                                error(failure)
                            }
                            liveRegion = LiveRegionMode.Polite
                        },
                        style.body.copy(color = if (failure == null) style.secondaryText else style.error),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    /** Estado de una conversación nueva. */
    @Composable
    public fun Empty(
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        BasicText(
            strings.empty,
            style = style.body.copy(color = style.secondaryText),
        )
    }

    /** Aviso de espera anunciado a las tecnologías de asistencia. */
    @Composable
    public fun Waiting(
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
        BasicText(
            strings.waiting,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style.body.copy(color = style.secondaryText),
        )
    }

    /** Error del turno con su descripción. */
    @Composable
    public fun Error(
        message: String,
        style: AgentChatStyle = AgentChatStyle.system(),
        strings: AgentChatStrings = AgentChatStrings(),
    ) {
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

private fun AgentChatStrings.voiceError(voice: AgentChatVoiceState): String? {
    val unavailable = (voice.error as? SpeechError.Unavailable)?.reason
    return when {
        voice.error == SpeechError.PermissionDenied -> voicePermissionDenied
        unavailable == SpeechUnavailableReason.NoMicrophone -> voiceNoMicrophone
        unavailable == SpeechUnavailableReason.LanguageNotSupported -> voiceUnsupportedLanguage
        voice.error == SpeechError.NoSpeech -> voiceNoSpeech
        voice.error == SpeechError.NoAudio -> voiceNoMicrophone
        voice.error is SpeechError.Unavailable -> voiceUnavailable
        voice.error != null -> voiceFailed
        else -> null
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
    val interaction = remember {
        MutableInteractionSource()
    }
    val focused by interaction.collectIsFocusedAsState()
    val background = if (enabled) style.accent else style.container
    Box(
        modifier
            .widthIn(min = style.controlSize)
            .heightIn(min = style.controlSize)
            .clip(style.controlShape)
            .background(background)
            .border(if (focused) 2.dp else 0.dp, if (focused) style.onAccent else background, style.controlShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(
                if (description ==
                    null
                ) {
                    Modifier
                } else {
                    Modifier.clearAndSetSemantics { contentDescription = description }
                },
            )
            .padding(horizontal = style.gap),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = style.body.copy(color = if (enabled) style.onAccent else style.secondaryText),
        )
    }
}
