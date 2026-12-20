package com.keltam.kore.agent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentChatScaffoldTest {
    private val call = KoreAgentToolCall(
        id = "1",
        name = "kore_dispatch",
        input = JsonObject(content = emptyMap()),
    )
    private val approval =
        AgentChatApproval(
            id = AgentChatApprovalId(
                turn = 1,
                call = 0,
            ),
            call = call,
            description = "Save note",
        )
    private val strings = AgentChatStrings()

    @Test
    fun replacesAllSlots() = runComposeUiTest {
        var state by mutableStateOf(value = AgentChatUiState())
        var replaceMessages by mutableStateOf(value = false)
        setContent {
            if (replaceMessages) {
                AgentChatScaffold(
                    state = state,
                    onIntent = {},
                    messages = { BasicText(text = "Custom history") },
                )
            } else {
                AgentChatScaffold(
                    state = state,
                    onIntent = {},
                    header = { BasicText(text = "Custom header") },
                    userMessage = { BasicText(text = "User: ${it.text}") },
                    assistantMessage = { BasicText(text = "Agent: ${it.text}") },
                    toolCall = { BasicText(text = "Step: ${it.description}") },
                    approval = { BasicText(text = "Confirmation: ${it.description}") },
                    input = { BasicText(text = "Custom input") },
                    empty = { BasicText(text = "Custom empty state") },
                )
            }
        }
        onNodeWithText(text = "Custom empty state").assertIsDisplayed()
        runOnIdle {
            state = AgentChatUiState(
                items = listOf(
                    AgentChatItem.User(text = "Hello"),
                    AgentChatItem.Assistant(text = "Ready"),
                    AgentChatItem.Step(
                        call = call,
                        description = "Save",
                        status = KoreAgentToolStatus.Running,
                    ),
                ),
                pendingApproval = approval,
            )
        }
        listOf(
            "Custom header",
            "User: Hello",
            "Agent: Ready",
            "Step: Save",
            "Confirmation: Save note",
            "Custom input",
        ).forEach { onNodeWithText(text = it).assertIsDisplayed() }
        runOnIdle { replaceMessages = true }
        onNodeWithText(text = "Custom history").assertIsDisplayed()
        onNodeWithText(text = "User: Hello").assertDoesNotExist()
    }

    @Test
    fun showsWaitingStateMarkdownStepsConfirmationAndError() = runComposeUiTest {
        var state by mutableStateOf(
            value = AgentChatUiState(
                running = true,
                thinking = true,
            ),
        )
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            AgentChatScaffold(
                state = state,
                onIntent = { intents.add(element = it) },
            )
        }
        onNodeWithText(text = strings.waiting).assertIsDisplayed()
        onNodeWithContentDescription(label = strings.input).assertIsNotEnabled()
        onNodeWithText(text = strings.cancel).performClick()
        runOnIdle {
            state = AgentChatUiState(
                items = listOf(AgentChatItem.User(text = "Hello"), AgentChatItem.Assistant(text = "## **Response**")),
                running = true,
                pendingApproval = approval,
            )
        }
        onNodeWithText(text = "Hello").assertIsDisplayed()
        onNodeWithText(text = "Response").assertIsDisplayed()
        onNodeWithText(text = approval.description).assertIsDisplayed()
        onNodeWithText(text = strings.approve).performClick()
        onNodeWithText(text = strings.reject).performClick()
        runOnIdle {
            assertEquals(
                expected = listOf(
                    AgentChatUiIntent.Cancel,
                    AgentChatUiIntent.Approve(id = approval.id),
                    AgentChatUiIntent.Reject(id = approval.id),
                ),
                actual = intents,
            )
        }
        val statuses = listOf(
            KoreAgentToolStatus.Running to strings.running,
            KoreAgentToolStatus.Succeeded to strings.succeeded,
            KoreAgentToolStatus.Failed to strings.failed,
            KoreAgentToolStatus.Cancelled to strings.cancelled,
        )
        for ((status, label) in statuses) {
            runOnIdle {
                state =
                    AgentChatUiState(
                        items = listOf(
                            element = AgentChatItem.Step(
                                call = call,
                                description = "Save",
                                status = status,
                            ),
                        ),
                    )
            }
            onNodeWithText(text = "Save").assertIsDisplayed()
            onNodeWithText(text = label).assertIsDisplayed()
        }
        runOnIdle { state = AgentChatUiState(error = "Offline") }
        onNodeWithText(
            text = "Offline",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun keepsInputCancelAndConfirmationFrom80To120Dp() = runComposeUiTest {
        var height by mutableStateOf(value = 120.dp)
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 300.dp,
                    height = height,
                ),
            ) {
                AgentChatScaffold(
                    state = AgentChatUiState(
                        input = "Draft",
                        running = true,
                        items = List(size = 30) { AgentChatItem.User(text = "Previous message $it") },
                        pendingApproval = approval,
                    ),
                    onIntent = { intents.add(element = it) },
                )
            }
        }
        for (size in listOf(120.dp, 100.dp, 80.dp)) {
            runOnIdle { height = size }
            onNodeWithText(text = strings.title).assertDoesNotExist()
            onNodeWithContentDescription(label = strings.input).assertIsDisplayed()
            onNodeWithText(text = approval.description).assertIsDisplayed()
            onNodeWithText(text = strings.cancel).assertIsDisplayed().performClick()
            onNodeWithText(text = strings.approve).assertIsDisplayed().performClick()
            onNodeWithText(text = strings.reject).assertIsDisplayed().performClick()
        }
        runOnIdle {
            assertEquals(
                expected = List(size = 3) {
                    listOf(
                        AgentChatUiIntent.Cancel,
                        AgentChatUiIntent.Approve(id = approval.id),
                        AgentChatUiIntent.Reject(id = approval.id),
                    )
                }.flatten(),
                actual = intents,
            )
        }
    }

    @Test
    fun supportsEditingAndSendingAt120DpWide() = runComposeUiTest {
        var state by mutableStateOf(value = AgentChatUiState())
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 120.dp,
                    height = 260.dp,
                ),
            ) {
                AgentChatScaffold(
                    state = state,
                    onIntent = { intent ->
                        if (intent is AgentChatUiIntent.UpdateInput) {
                            state = state.copy(input = intent.text)
                        }
                        intents += intent
                    },
                )
            }
        }
        val editor = onNodeWithContentDescription(label = strings.input)
        editor.assertIsDisplayed().assertWidthIsAtLeast(expectedMinWidth = 60.dp).performTextInput(text = "Hello")
        onNodeWithContentDescription(label = strings.send).assertIsDisplayed().performClick()
        runOnIdle {
            state = state.copy(
                running = true,
                pendingApproval = approval,
            )
        }
        editor.assertWidthIsAtLeast(expectedMinWidth = 60.dp)
        onNodeWithContentDescription(label = strings.approve).assertIsDisplayed().performClick()
        onNodeWithContentDescription(label = strings.reject).assertIsDisplayed().performClick()
        onNodeWithContentDescription(label = strings.cancel).assertIsDisplayed().performClick()
        runOnIdle {
            assertEquals(
                expected = "Hello",
                actual = state.input,
            )
            assertEquals(
                expected = listOf(
                    AgentChatUiIntent.Send,
                    AgentChatUiIntent.Approve(id = approval.id),
                    AgentChatUiIntent.Reject(id = approval.id),
                    AgentChatUiIntent.Cancel,
                ),
                actual = intents.filterNot { it is AgentChatUiIntent.UpdateInput },
            )
        }
    }

    @Test
    fun stacksDescriptionAndActionsFrom72To120DpWide() = runComposeUiTest {
        var width by mutableStateOf(value = 120.dp)
        var height by mutableStateOf(value = 140.dp)
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(
                modifier = Modifier.size(
                    width = width,
                    height = height,
                ),
            ) {
                AgentChatDefaults.Approval(
                    approval = approval,
                    onIntent = { intents.add(element = it) },
                    strings = strings,
                )
            }
        }

        val description = onNodeWithText(text = approval.description)
        val approve = onNodeWithContentDescription(label = strings.approve)
        val reject = onNodeWithContentDescription(label = strings.reject)
        for (size in listOf(72.dp, 96.dp, 120.dp)) {
            runOnIdle { width = size }
            description.assertIsDisplayed().assertWidthIsAtLeast(expectedMinWidth = size)
            approve.assertIsDisplayed().assertIsEnabled()
            reject.assertIsDisplayed().assertIsEnabled()
            val descriptionBounds = description.fetchSemanticsNode().boundsInRoot
            val approveBounds = approve.fetchSemanticsNode().boundsInRoot
            assertTrue(actual = descriptionBounds.bottom <= approveBounds.top)
            approve.performClick()
            reject.performClick()
        }

        runOnIdle { height = 20.dp }
        approve.assertIsNotEnabled()
        reject.assertIsDisplayed().assertIsEnabled().performClick()
        runOnIdle {
            val decisions =
                listOf(AgentChatUiIntent.Approve(id = approval.id), AgentChatUiIntent.Reject(id = approval.id))
            assertEquals(
                expected = List(size = 3) { decisions }.flatten() + AgentChatUiIntent.Reject(id = approval.id),
                actual = intents,
            )
        }
    }

    @Test
    fun keepsMinimumInputHeightWithLongDescriptionFrom160To300Dp() = runComposeUiTest {
        var height by mutableStateOf(value = 160.dp)
        val style = AgentChatStyle()
        val longApproval = approval.copy(description = "Save the note and all its changes. ".repeat(n = 40))
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 300.dp,
                    height = height,
                ),
            ) {
                AgentChatScaffold(
                    state = AgentChatUiState(pendingApproval = longApproval),
                    onIntent = {},
                    style = style,
                )
            }
        }
        for (size in listOf(160.dp, 180.dp, 220.dp, 260.dp, 300.dp)) {
            runOnIdle { height = size }
            onNodeWithText(text = strings.title).assertIsDisplayed()
            onNodeWithText(text = longApproval.description).assertIsDisplayed()
            onNodeWithText(text = strings.approve).assertIsDisplayed().assertIsEnabled()
            onNodeWithText(text = strings.reject).assertIsDisplayed()
            onNodeWithContentDescription(
                label = strings.input,
            ).assertIsDisplayed().assertHeightIsAtLeast(expectedMinHeight = style.controlSize)
        }
    }

    @Test
    fun keepsInputRowAboveAndBelow56DpWithVoiceNotice() = runComposeUiTest {
        var height by mutableStateOf(value = 55.dp)
        val style = AgentChatStyle()
        val state = AgentChatUiState(
            voice = AgentChatVoiceState(
                availability = SpeechAvailability.Available,
                listening = true,
            ),
        )
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 300.dp,
                    height = height,
                ),
            ) {
                AgentChatDefaults.Input(
                    state = state,
                    onIntent = {},
                    style = style,
                )
            }
        }

        for (size in listOf(55.dp, 57.dp)) {
            runOnIdle { height = size }
            onNodeWithContentDescription(
                label = strings.input,
            ).assertIsDisplayed().assertHeightIsAtLeast(expectedMinHeight = style.controlSize)
            onNodeWithContentDescription(
                label = strings.startDictation,
            ).assertIsDisplayed().assertHeightIsAtLeast(expectedMinHeight = style.controlSize)
            onNodeWithText(
                text = strings.send,
            ).assertIsDisplayed().assertHeightIsAtLeast(expectedMinHeight = style.controlSize)
            val notice = onNodeWithText(text = strings.voiceListening)
            if (size < 56.dp) {
                notice.assertDoesNotExist()
            } else {
                notice.assertExists()
            }
        }
    }

    @Test
    fun unavailableVoiceHidesControlsAndAnnouncesOnlyFailedAttempts() = runComposeUiTest {
        val reason = SpeechUnavailableReason.NoMicrophone
        var state by mutableStateOf(
            value = AgentChatUiState(
                voice = AgentChatVoiceState(availability = SpeechAvailability.Unavailable(reason = reason)),
            ),
        )
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 300.dp,
                    height = 120.dp,
                ),
            ) {
                AgentChatDefaults.Input(
                    state = state,
                    onIntent = {},
                    style = AgentChatStyle(),
                )
            }
        }

        onNodeWithContentDescription(label = strings.startDictation).assertDoesNotExist()
        onNodeWithContentDescription(label = strings.enableVoiceMode).assertDoesNotExist()
        onNodeWithText(text = strings.voiceNoMicrophone).assertDoesNotExist()

        runOnIdle { state = state.copy(voice = state.voice.copy(error = SpeechError.Unavailable(reason = reason))) }
        onNodeWithText(text = strings.voiceNoMicrophone).assertIsDisplayed()
        onNodeWithContentDescription(label = strings.enableVoiceMode).assertDoesNotExist()
    }

    @Test
    fun followsTheEndOnlyWhenAlreadyNearIt() = runComposeUiTest {
        var state by mutableStateOf(
            value = AgentChatUiState(items = List(size = 30) { AgentChatItem.User(text = "Message $it") }),
        )
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 300.dp,
                    height = 260.dp,
                ),
            ) {
                AgentChatScaffold(
                    state = state,
                    onIntent = {},
                )
            }
        }

        onNodeWithText(text = "Message 29").assertIsDisplayed()
        onNode(matcher = hasScrollToIndexAction()).performScrollToIndex(index = 0)
        runOnIdle { state = state.copy(items = state.items + AgentChatItem.User(text = "New message")) }
        onNodeWithText(text = "Message 0").assertIsDisplayed()
        onNodeWithText(text = "New message").assertDoesNotExist()

        onNode(matcher = hasScrollToIndexAction()).performScrollToIndex(index = 30)
        runOnIdle {
            state = state.copy(
                running = true,
                thinking = true,
            )
        }
        onNodeWithText(text = strings.waiting).assertIsDisplayed()
        runOnIdle {
            state = state.copy(
                running = false,
                thinking = false,
                error = "Offline",
            )
        }
        onNodeWithText(
            text = "Offline",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun offersImeSendAndKeepsEditableSemantics() = runComposeUiTest {
        var state by mutableStateOf(value = AgentChatUiState())
        var sent = 0
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 140.dp,
                    height = 240.dp,
                ),
            ) {
                AgentChatScaffold(
                    state = state,
                    onIntent = { intent ->
                        when (intent) {
                            is AgentChatUiIntent.UpdateInput -> state = state.copy(input = intent.text)
                            AgentChatUiIntent.Send -> sent++
                            else -> Unit
                        }
                    },
                )
            }
        }
        val editor = onNode(matcher = hasSetTextAction() and hasImeAction(actionType = ImeAction.Send))
        onNodeWithContentDescription(label = strings.input).assertExists()
        onNodeWithText(text = strings.input).assertDoesNotExist()
        editor.performClick().performImeAction()
        runOnIdle {
            assertEquals(
                expected = 0,
                actual = sent,
            )
        }
        editor.performTextInput(text = "Hello")
        val send = onNodeWithContentDescription(label = strings.send)
        send.assertIsEnabled()
        onNodeWithText(text = "↑").assertDoesNotExist()
        editor.performImeAction()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = sent,
            )
        }
    }

    @Test
    fun embedsHistoryInAScrollableParentWithBoundedHeight() = runComposeUiTest {
        setContent {
            Column(
                modifier = Modifier
                    .size(
                        width = 300.dp,
                        height = 240.dp,
                    )
                    .verticalScroll(state = rememberScrollState()),
            ) {
                AgentChatScaffold(
                    state = AgentChatUiState(items = List(size = 20) { AgentChatItem.User(text = "Message $it") }),
                    onIntent = {},
                    modifier = Modifier.heightIn(max = 240.dp),
                )
            }
        }
        onNodeWithText(text = "Message 19").assertIsDisplayed()
        onNodeWithContentDescription(label = strings.input).assertIsDisplayed()
    }

    @Test
    fun enterSendsAndShiftEnterAddsANewline() = runComposeUiTest {
        val greeting = "Hello"
        var state by mutableStateOf(value = AgentChatUiState(input = greeting))
        var sent = 0
        setContent {
            AgentChatScaffold(
                state = state,
                onIntent = { intent ->
                    when (intent) {
                        is AgentChatUiIntent.UpdateInput -> state = state.copy(input = intent.text)
                        AgentChatUiIntent.Send -> sent++
                        else -> Unit
                    }
                },
            )
        }
        val editor = onNodeWithContentDescription(label = strings.input)
        editor.performClick()
        editor.performKeyInput { withKeyDown(key = Key.ShiftLeft) { pressKey(key = Key.Enter) } }
        runOnIdle {
            assertEquals(
                expected = greeting,
                actual = state.input.replace(
                    oldValue = "\n",
                    newValue = "",
                ),
            )
            assertEquals(
                expected = greeting.length + 1,
                actual = state.input.length,
            )
            assertEquals(
                expected = 0,
                actual = sent,
            )
        }
        editor.performKeyInput { pressKey(key = Key.Enter) }
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = sent,
            )
        }
    }
}
