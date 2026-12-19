package com.keltam.kore.agent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentChatBubbleSizeTest {
    @Test
    fun conservaLosControlesAlReducirElChatAbiertoPorDebajoDe160Dp() = runComposeUiTest {
        val strings = AgentChatStrings()
        var height by mutableStateOf(280.dp)
        setContent {
            Box(Modifier.size(320.dp, height)) {
                ChatBubble(
                    AgentChatUiState(),
                    {},
                    Modifier,
                    AgentChatStyle(),
                    strings,
                    insets = WindowInsets(0, 0, 0, 0),
                )
            }
        }

        val launcher = onNodeWithContentDescription(strings.open)
        launcher.performClick()
        runOnIdle { height = 120.dp }
        onNodeWithContentDescription(strings.expand).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.collapse).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.minimize).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.restore).assertIsDisplayed().performClick()
        launcher.performClick()
        onNodeWithContentDescription(strings.close).assertIsDisplayed().performClick()
        launcher.assertIsDisplayed()
    }

    @Test
    fun mueveLaBurbujaSoloConAltYFlechas() = runComposeUiTest {
        val strings = AgentChatStrings()
        setContent {
            Box(Modifier.size(320.dp, 280.dp)) {
                ChatBubble(AgentChatUiState(), {}, Modifier, AgentChatStyle(), strings, WindowInsets(0, 0, 0, 0))
            }
        }
        val launcher = onNodeWithContentDescription(strings.open)
        launcher.performClick()
        onNodeWithContentDescription(strings.close).performClick()
        val initial = launcher.fetchSemanticsNode().boundsInRoot
        launcher.performKeyInput { pressKey(Key.DirectionLeft) }
        assertEquals(initial, launcher.fetchSemanticsNode().boundsInRoot)
        launcher.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
        assertTrue(launcher.fetchSemanticsNode().boundsInRoot.left < initial.left)
    }

    @Test
    fun respetaInsetsAlReducirCadaEjeYMoverConAccionesSemanticas() = runComposeUiTest {
        val strings = AgentChatStrings()
        val left = 11
        val top = 13
        val right = 17
        val bottom = 19
        var width by mutableStateOf(320.dp)
        var height by mutableStateOf(280.dp)
        setContent {
            Box(
                Modifier
                    .size(width, height)
                    .testTag("zona"),
            ) {
                ChatBubble(
                    AgentChatUiState(),
                    {},
                    Modifier,
                    AgentChatStyle(),
                    strings,
                    insets = WindowInsets(left, top, right, bottom),
                )
            }
        }
        val launcher = onNodeWithContentDescription(strings.open)

        fun assertPosition(
            dockedRight: Boolean,
            fraction: Float,
        ) {
            launcher.assertIsDisplayed()
            val bounds = launcher.fetchSemanticsNode().boundsInRoot
            val zone = onNodeWithTag("zona").fetchSemanticsNode().boundsInRoot
            assertEquals(
                if (dockedRight) zone.right - right else zone.left + left,
                if (dockedRight) bounds.right else bounds.left,
                absoluteTolerance = 1f,
            )
            val travel = zone.height - top - bottom - bounds.height
            assertEquals(
                zone.top + top + travel * fraction,
                bounds.top,
                absoluteTolerance = 1f,
            )
            assertTrue(bounds.bottom <= zone.bottom - bottom)
        }

        assertPosition(
            dockedRight = true,
            fraction = 0.8f,
        )
        runOnIdle { width = 120.dp }
        assertPosition(
            dockedRight = true,
            fraction = 0.8f,
        )
        launcher.performCustomAccessibilityActionWithLabel(strings.dockLeft)
        assertPosition(
            dockedRight = false,
            fraction = 0.8f,
        )
        runOnIdle { height = 100.dp }
        assertPosition(
            dockedRight = false,
            fraction = 0.8f,
        )
        launcher.performCustomAccessibilityActionWithLabel(strings.moveUp)
        assertPosition(
            dockedRight = false,
            fraction = 0.7f,
        )
        launcher.performCustomAccessibilityActionWithLabel(strings.moveDown)
        launcher.performCustomAccessibilityActionWithLabel(strings.dockRight)
        assertPosition(
            dockedRight = true,
            fraction = 0.8f,
        )
    }
}
