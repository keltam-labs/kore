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
        var height by mutableStateOf(value = 280.dp)
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 320.dp,
                    height = height,
                ),
            ) {
                ChatBubble(
                    state = AgentChatUiState(),
                    onIntent = {},
                    modifier = Modifier,
                    style = AgentChatStyle(),
                    strings = strings,
                    insets = WindowInsets(
                        left = 0,
                        top = 0,
                        right = 0,
                        bottom = 0,
                    ),
                )
            }
        }

        val launcher = onNodeWithContentDescription(label = strings.open)
        launcher.performClick()
        runOnIdle { height = 120.dp }
        onNodeWithContentDescription(label = strings.expand).assertIsDisplayed().performClick()
        onNodeWithContentDescription(label = strings.collapse).assertIsDisplayed().performClick()
        onNodeWithContentDescription(label = strings.minimize).assertIsDisplayed().performClick()
        onNodeWithContentDescription(label = strings.restore).assertIsDisplayed().performClick()
        launcher.performClick()
        onNodeWithContentDescription(label = strings.close).assertIsDisplayed().performClick()
        launcher.assertIsDisplayed()
    }

    @Test
    fun mueveLaBurbujaSoloConAltYFlechas() = runComposeUiTest {
        val strings = AgentChatStrings()
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 320.dp,
                    height = 280.dp,
                ),
            ) {
                ChatBubble(
                    state = AgentChatUiState(),
                    onIntent = {},
                    modifier = Modifier,
                    style = AgentChatStyle(),
                    strings = strings,
                    insets = WindowInsets(
                        left = 0,
                        top = 0,
                        right = 0,
                        bottom = 0,
                    ),
                )
            }
        }
        val launcher = onNodeWithContentDescription(label = strings.open)
        launcher.performClick()
        onNodeWithContentDescription(label = strings.close).performClick()
        val initial = launcher.fetchSemanticsNode().boundsInRoot
        launcher.performKeyInput { pressKey(key = Key.DirectionLeft) }
        assertEquals(
            expected = initial,
            actual = launcher.fetchSemanticsNode().boundsInRoot,
        )
        launcher.performKeyInput { withKeyDown(key = Key.AltLeft) { pressKey(key = Key.DirectionLeft) } }
        assertTrue(actual = launcher.fetchSemanticsNode().boundsInRoot.left < initial.left)
    }

    @Test
    fun respetaInsetsAlReducirCadaEjeYMoverConAccionesSemanticas() = runComposeUiTest {
        val strings = AgentChatStrings()
        val left = 11
        val top = 13
        val right = 17
        val bottom = 19
        var width by mutableStateOf(value = 320.dp)
        var height by mutableStateOf(value = 280.dp)
        setContent {
            Box(
                modifier = Modifier
                    .size(
                        width = width,
                        height = height,
                    )
                    .testTag(tag = "zona"),
            ) {
                ChatBubble(
                    state = AgentChatUiState(),
                    onIntent = {},
                    modifier = Modifier,
                    style = AgentChatStyle(),
                    strings = strings,
                    insets = WindowInsets(
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                    ),
                )
            }
        }
        val launcher = onNodeWithContentDescription(label = strings.open)

        fun assertPosition(
            dockedRight: Boolean,
            fraction: Float,
        ) {
            launcher.assertIsDisplayed()
            val bounds = launcher.fetchSemanticsNode().boundsInRoot
            val zone = onNodeWithTag(testTag = "zona").fetchSemanticsNode().boundsInRoot
            assertEquals(
                expected = if (dockedRight) zone.right - right else zone.left + left,
                actual = if (dockedRight) bounds.right else bounds.left,
                absoluteTolerance = 1f,
            )
            val travel = zone.height - top - bottom - bounds.height
            assertEquals(
                expected = zone.top + top + travel * fraction,
                actual = bounds.top,
                absoluteTolerance = 1f,
            )
            assertTrue(actual = bounds.bottom <= zone.bottom - bottom)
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
        launcher.performCustomAccessibilityActionWithLabel(label = strings.dockLeft)
        assertPosition(
            dockedRight = false,
            fraction = 0.8f,
        )
        runOnIdle { height = 100.dp }
        assertPosition(
            dockedRight = false,
            fraction = 0.8f,
        )
        launcher.performCustomAccessibilityActionWithLabel(label = strings.moveUp)
        assertPosition(
            dockedRight = false,
            fraction = 0.7f,
        )
        launcher.performCustomAccessibilityActionWithLabel(label = strings.moveDown)
        launcher.performCustomAccessibilityActionWithLabel(label = strings.dockRight)
        assertPosition(
            dockedRight = true,
            fraction = 0.8f,
        )
    }
}
