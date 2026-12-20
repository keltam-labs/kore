package com.keltam.kore.agent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentChatMarkdownTest {
    @Test
    fun appliesEmphasisNextToTextAndPreservesLooseMarkers() {
        val style = AgentChatStyle()
        val text = markdownInline(
            text = "*one* __two__ **three** _four_ `*code*`",
            style = style,
        )
        assertEquals(
            expected = "one two three four *code*",
            actual = text.text,
        )
        assertEquals(
            expected = listOf(FontStyle.Italic, null, null, FontStyle.Italic, null),
            actual = text.spanStyles.map { it.item.fontStyle },
        )
        assertEquals(
            expected = listOf(null, FontWeight.Bold, FontWeight.Bold, null, null),
            actual = text.spanStyles.map { it.item.fontWeight },
        )
        for (source in listOf("* a *", "** a **", "*a *", "__ a__", "_a _", "Markers: * _ ** __", "**unclosed *")) {
            val literal = markdownInline(
                text = source,
                style = style,
            )
            assertEquals(
                expected = source,
                actual = literal.text,
            )
            assertTrue(
                actual = literal.spanStyles.isEmpty(),
                message = source,
            )
        }
        val mixed = markdownInline(
            text = "**unclosed * and *valid*",
            style = style,
        )
        assertEquals(
            expected = "**unclosed * and valid",
            actual = mixed.text,
        )
        assertEquals(
            expected = 1,
            actual = mixed.spanStyles.size,
        )
    }

    @Test
    fun checksCharacterBeforeEachDelimiter() {
        val style = AgentChatStyle()
        val source = "a__literal__ b_c_d ***literal***; _valid_, **also**"
        val text = markdownInline(
            text = source,
            style = style,
        )
        assertEquals(
            expected = "a__literal__ b_c_d ***literal***; valid, also",
            actual = text.text,
        )
        assertEquals(
            expected = 2,
            actual = text.spanStyles.size,
        )
    }

    @Test
    fun rendersHeadingWithWeightAndNoFontSize() = runComposeUiTest {
        var body by mutableStateOf(value = AgentChatStyle().body)
        setContent {
            val style = AgentChatStyle(
                title = TextStyle(fontWeight = FontWeight.Bold),
                body = body,
            )
            AgentChatDefaults.AssistantMessage(
                item = AgentChatItem.Assistant(text = "# Heading"),
                style = style,
            )
        }
        onNodeWithText(text = "Heading").assertIsDisplayed()
        runOnIdle { body = TextStyle.Default }
        onNodeWithText(text = "Heading").assertIsDisplayed()
    }

    @Test
    fun rendersListsAndPreservesAllLinesOfAnUnclosedFence() = runComposeUiTest {
        val source = "# Heading\n- **Item**\n2. _Second_\n\n```kt\n  one()\n```\n\n  ~~~kt\n  two()\n\n  three()\n"
        setContent {
            AgentChatDefaults.AssistantMessage(
                item = AgentChatItem.Assistant(text = source),
                style = AgentChatStyle(),
            )
        }
        listOf("Heading", "•", "Item", "2.", "Second", "  one()", "  ~~~kt\n  two()\n\n  three()\n")
            .forEach { onNodeWithText(text = it).assertIsDisplayed() }
    }

    @Test
    fun keepsLongResponseBlocksWhenOtherContentChanges() = runComposeUiTest {
        val source = (1..240).joinToString(separator = "\n\n") { "Paragraph **$it**" }
        var draft by mutableStateOf(value = "")
        setContent {
            Column(modifier = Modifier.verticalScroll(state = rememberScrollState())) {
                BasicText(text = draft)
                AgentChatDefaults.AssistantMessage(
                    item = AgentChatItem.Assistant(text = source),
                    style = AgentChatStyle(),
                )
            }
        }
        onNodeWithText(text = "Paragraph 1").assertIsDisplayed()
        onNodeWithText(text = "Paragraph 240").assertExists()
        runOnIdle { draft = "New draft" }
        onNodeWithText(text = "New draft").assertIsDisplayed()
        onNodeWithText(text = "Paragraph 1").assertIsDisplayed()
        onNodeWithText(text = "Paragraph 240").assertExists()
    }
}
