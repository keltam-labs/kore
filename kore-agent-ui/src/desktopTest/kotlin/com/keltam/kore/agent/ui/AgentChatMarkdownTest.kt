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
    fun aplicaEnfasisPegadoAlTextoYConservaMarcasSueltas() {
        val style = AgentChatStyle()
        val text = markdownInline(
            text = "*uno* __dos__ **tres** _cuatro_ `*código*`",
            style = style,
        )
        assertEquals(
            expected = "uno dos tres cuatro *código*",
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
        for (source in listOf("* a *", "** a **", "*a *", "__ a__", "_a _", "Marcas: * _ ** __", "**sin cerrar *")) {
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
            text = "**sin cerrar * y *válido*",
            style = style,
        )
        assertEquals(
            expected = "**sin cerrar * y válido",
            actual = mixed.text,
        )
        assertEquals(
            expected = 1,
            actual = mixed.spanStyles.size,
        )
    }

    @Test
    fun compruebaElCaracterAnteriorDeCadaDelimitador() {
        val style = AgentChatStyle()
        val source = "a__literal__ b_c_d ***literal***; _válido_, **también**"
        val text = markdownInline(
            text = source,
            style = style,
        )
        assertEquals(
            expected = "a__literal__ b_c_d ***literal***; válido, también",
            actual = text.text,
        )
        assertEquals(
            expected = 2,
            actual = text.spanStyles.size,
        )
    }

    @Test
    fun dibujaTituloConPesoYSinTamanoDeFuente() = runComposeUiTest {
        var body by mutableStateOf(value = AgentChatStyle().body)
        setContent {
            val style = AgentChatStyle(
                title = TextStyle(fontWeight = FontWeight.Bold),
                body = body,
            )
            AgentChatDefaults.AssistantMessage(
                item = AgentChatItem.Assistant(text = "# Título"),
                style = style,
            )
        }
        onNodeWithText(text = "Título").assertIsDisplayed()
        runOnIdle { body = TextStyle.Default }
        onNodeWithText(text = "Título").assertIsDisplayed()
    }

    @Test
    fun dibujaListasYConservaTodasLasLineasDeLaCercaAbierta() = runComposeUiTest {
        val source = "# Título\n- **Elemento**\n2. _Segundo_\n\n```kt\n  uno()\n```\n\n  ~~~kt\n  dos()\n\n  tres()\n"
        setContent {
            AgentChatDefaults.AssistantMessage(
                item = AgentChatItem.Assistant(text = source),
                style = AgentChatStyle(),
            )
        }
        listOf("Título", "•", "Elemento", "2.", "Segundo", "  uno()", "  ~~~kt\n  dos()\n\n  tres()\n")
            .forEach { onNodeWithText(text = it).assertIsDisplayed() }
    }

    @Test
    fun conservaLosBloquesDeUnaRespuestaLargaAlCambiarOtroContenido() = runComposeUiTest {
        val source = (1..240).joinToString(separator = "\n\n") { "Párrafo **$it**" }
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
        onNodeWithText(text = "Párrafo 1").assertIsDisplayed()
        onNodeWithText(text = "Párrafo 240").assertExists()
        runOnIdle { draft = "Borrador nuevo" }
        onNodeWithText(text = "Borrador nuevo").assertIsDisplayed()
        onNodeWithText(text = "Párrafo 1").assertIsDisplayed()
        onNodeWithText(text = "Párrafo 240").assertExists()
    }
}
