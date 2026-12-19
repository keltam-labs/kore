package com.keltam.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Forma de presentar una misma sesión del chat. */
public enum class AgentChatMode {
    Bubble,
    Panel,
    Embedded,
}

/**
 * Resuelve una sesión de Koin y la presenta en [mode]. Monta el chat junto al host de navegación
 * para mantener la sesión al cambiar de destino. Usa la burbuja o el panel sobre un
 * contenedor acotado que ocupe la zona de la app. El modo embebido requiere un alto
 * acotado. Si el padre desplaza en vertical, fija el alto con `Modifier.heightIn(max = …)`.
 * Con el lanzador o la pestaña enfocados, Alt+flechas mueve la burbuja.
 *
 * @param config Si es null, el ViewModel resuelve la configuración desde Koin. Un valor explícito
 * se pasa al crear el ViewModel de la sesión.
 */
@Composable
public fun AgentChat(
    modifier: Modifier = Modifier,
    mode: AgentChatMode = AgentChatMode.Bubble,
    config: AgentChatConfig? = null,
    style: AgentChatStyle = AgentChatStyle.system(),
    strings: AgentChatStrings = AgentChatStrings(),
) {
    val model = agentChatViewModel(
        owner = rememberAgentChatOwner(),
        config = config,
    )
    DisposableEffect(
        key1 = model,
        key2 = mode,
    ) {
        onDispose { model.onChatHidden() }
    }
    val state by model.uiStateFlow.collectAsState()
    val onIntent = model::execUiIntent
    when (mode) {
        AgentChatMode.Embedded -> AgentChatScaffold(
            state = state,
            onIntent = onIntent,
            modifier = modifier,
            style = style,
            strings = strings,
        )
        AgentChatMode.Panel -> Box(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(insets = WindowInsets.safeDrawing),
            contentAlignment = Alignment.CenterEnd,
        ) {
            AgentChatScaffold(
                state = state,
                onIntent = onIntent,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxSize(),
                style = style,
                strings = strings,
            )
        }
        AgentChatMode.Bubble -> ChatBubble(
            state = state,
            onIntent = onIntent,
            modifier = modifier,
            style = style,
            strings = strings,
            onHidden = model::onChatHidden,
        )
    }
}

private enum class BubbleView { Launcher, Tab, Conversation, Panel }

private enum class DockEdge { Start, End }

@Composable
internal fun ChatBubble(
    state: AgentChatUiState,
    onIntent: (AgentChatUiIntent) -> Unit,
    modifier: Modifier,
    style: AgentChatStyle,
    strings: AgentChatStrings,
    insets: WindowInsets = WindowInsets.safeDrawing,
    onHidden: () -> Unit = { onIntent(AgentChatUiIntent.StopListening) },
) {
    var view by rememberSaveable { mutableStateOf(value = BubbleView.Launcher) }
    var edge by rememberSaveable { mutableStateOf(value = DockEdge.End) }
    var verticalFraction by rememberSaveable { mutableStateOf(value = 0.8f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dockedRight = (edge == DockEdge.End) != rtl
    val focus = remember {
        FocusRequester()
    }
    var restoreFocus by remember { mutableStateOf(value = false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(insets = insets),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        if (view == BubbleView.Launcher || view == BubbleView.Tab) {
            val isTab = view == BubbleView.Tab
            val width =
                minOf(
                    a = maxWidth,
                    b = if (isTab) {
                        style.controlSize
                    } else {
                        maxOf(
                            a = 76.dp,
                            b = style.controlSize,
                        )
                    },
                )
            val height = minOf(
                a = maxHeight,
                b = style.controlSize,
            )
            val density = LocalDensity.current
            val travelX = (
                constraints.maxWidth - with(
                    receiver = density,
                ) { width.roundToPx() }
            ).coerceAtLeast(minimumValue = 0).toFloat()
            val travelY = (
                constraints.maxHeight - with(
                    receiver = density,
                ) { height.roundToPx() }
            ).coerceAtLeast(minimumValue = 0).toFloat()
            var dragPosition by remember(
                key1 = travelX,
                key2 = travelY,
                key3 = rtl,
            ) { mutableStateOf<Offset?>(value = null) }
            val dockPosition = Offset(
                x = if (dockedRight) travelX else 0f,
                y = verticalFraction * travelY,
            )

            fun dock(right: Boolean) {
                edge = if (right != rtl) DockEdge.End else DockEdge.Start
            }

            fun moveVertically(delta: Float) {
                verticalFraction = (verticalFraction + delta).coerceIn(
                    minimumValue = 0f,
                    maximumValue = 1f,
                )
            }

            if (restoreFocus) {
                LaunchedEffect(key1 = view) {
                    focus.requestFocus()
                    restoreFocus = false
                }
            }
            ChatButton(
                label = if (isTab) (if (dockedRight) "‹" else "›") else strings.bubbleLabel,
                style = style,
                modifier = Modifier
                    .absoluteOffset {
                        val position = dragPosition ?: dockPosition
                        IntOffset(
                            x = position.x.roundToInt(),
                            y = position.y.roundToInt(),
                        )
                    }
                    .size(
                        width = width,
                        height = height,
                    )
                    .focusRequester(focusRequester = focus)
                    .onPreviewKeyEvent { event ->
                        if (!event.isAltPressed || event.type != KeyEventType.KeyDown) {
                            return@onPreviewKeyEvent false
                        }
                        when (event.key) {
                            Key.DirectionLeft -> dock(right = false)
                            Key.DirectionRight -> dock(right = true)
                            Key.DirectionUp -> moveVertically(delta = -0.1f)
                            Key.DirectionDown -> moveVertically(delta = 0.1f)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(label = strings.dockLeft) {
                                dock(right = false)
                                true
                            },
                            CustomAccessibilityAction(label = strings.dockRight) {
                                dock(right = true)
                                true
                            },
                            CustomAccessibilityAction(label = strings.moveUp) {
                                moveVertically(delta = -0.1f)
                                true
                            },
                            CustomAccessibilityAction(label = strings.moveDown) {
                                moveVertically(delta = 0.1f)
                                true
                            },
                        )
                    }
                    .pointerInput(travelX, travelY, rtl, isTab) {
                        detectDragGestures(
                            onDragStart = {
                                val right = (edge == DockEdge.End) != rtl
                                dragPosition = Offset(
                                    x = if (right) travelX else 0f,
                                    y = verticalFraction * travelY,
                                )
                            },
                            onDragEnd = {
                                dragPosition?.let {
                                    if (travelX > 0f) {
                                        dock(right = it.x >= travelX / 2f)
                                    }
                                    if (travelY > 0f) {
                                        verticalFraction = it.y / travelY
                                    }
                                }
                                dragPosition = null
                            },
                            onDragCancel = { dragPosition = null },
                        ) { change, delta ->
                            change.consume()
                            dragPosition = dragPosition?.let {
                                Offset(
                                    x = (it.x + delta.x).coerceIn(
                                        minimumValue = 0f,
                                        maximumValue = travelX,
                                    ),
                                    y = (
                                        it.y +
                                            delta.y
                                    ).coerceIn(
                                        minimumValue = 0f,
                                        maximumValue = travelY,
                                    ),
                                )
                            }
                        }
                    },
                description = if (isTab) strings.restore else strings.open,
                onClick = {
                    view = if (isTab) BubbleView.Launcher else BubbleView.Conversation
                    restoreFocus = true
                },
            )
        } else {
            val expanded = view == BubbleView.Panel
            val compact = maxHeight < 160.dp
            val showTitle = maxHeight >= 200.dp
            val headerStyle = if (compact) {
                style.copy(
                    controlSize = minOf(
                        a = style.controlSize,
                        b = 28.dp,
                    ),
                )
            } else {
                style
            }
            val alignment = if (edge == DockEdge.End) Alignment.CenterEnd else Alignment.CenterStart
            val dimensions = if (expanded) {
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxSize()
            } else {
                Modifier
                    .widthIn(max = 360.dp)
                    .heightIn(max = 480.dp)
                    .fillMaxSize()
            }
            val headerFocus = remember {
                FocusRequester()
            }
            val header: @Composable () -> Unit = {
                LaunchedEffect(key1 = Unit) {
                    if (restoreFocus) {
                        headerFocus.requestFocus()
                        restoreFocus = false
                    }
                }
                Column {
                    Row(
                        modifier = Modifier.horizontalScroll(state = rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(space = style.gap),
                    ) {
                        ChatButton(
                            label = "−",
                            style = headerStyle,
                            modifier = Modifier.focusRequester(focusRequester = headerFocus),
                            description = strings.minimize,
                        ) {
                            onHidden()
                            view = BubbleView.Tab
                            restoreFocus = true
                        }
                        ChatButton(
                            label = if (expanded) "↙" else "↗",
                            style = headerStyle,
                            description = if (expanded) strings.collapse else strings.expand,
                        ) {
                            view = if (expanded) BubbleView.Conversation else BubbleView.Panel
                        }
                        ChatButton(
                            label = "×",
                            style = headerStyle,
                            description = strings.close,
                        ) {
                            onHidden()
                            view = BubbleView.Launcher
                            restoreFocus = true
                        }
                    }
                    if (showTitle) {
                        AgentChatDefaults.Header(
                            style = style,
                            strings = strings,
                        )
                    }
                }
            }
            val chatModifier = Modifier
                .align(alignment = alignment)
                .then(other = dimensions)
            if (compact) {
                Column(modifier = chatModifier.clip(shape = style.shape).background(color = style.surface)) {
                    header()
                    AgentChatScaffold(
                        state = state,
                        onIntent = onIntent,
                        modifier = Modifier.fillMaxSize(),
                        style = style,
                        strings = strings,
                    )
                }
            } else {
                AgentChatScaffold(
                    state = state,
                    onIntent = onIntent,
                    modifier = chatModifier,
                    style = style,
                    strings = strings,
                    header = header,
                )
            }
        }
    }
}
