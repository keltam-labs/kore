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
        val text = markdownInline("*uno* __dos__ **tres** _cuatro_ `*código*`", style)
        assertEquals("uno dos tres cuatro *código*", text.text)
        assertEquals(
            listOf(FontStyle.Italic, null, null, FontStyle.Italic, null),
            text.spanStyles.map { it.item.fontStyle },
        )
        assertEquals(
            listOf(null, FontWeight.Bold, FontWeight.Bold, null, null),
            text.spanStyles.map { it.item.fontWeight },
        )
        for (source in listOf("* a *", "** a **", "*a *", "__ a__", "_a _", "Marcas: * _ ** __", "**sin cerrar *")) {
            val literal = markdownInline(source, style)
            assertEquals(source, literal.text)
            assertTrue(literal.spanStyles.isEmpty(), source)
        }
        val mixed = markdownInline("**sin cerrar * y *válido*", style)
        assertEquals("**sin cerrar * y válido", mixed.text)
        assertEquals(1, mixed.spanStyles.size)
    }

    @Test
    fun compruebaElCaracterAnteriorDeCadaDelimitador() {
        val style = AgentChatStyle()
        val source = "a__literal__ b_c_d ***literal***; _válido_, **también**"
        val text = markdownInline(source, style)
        assertEquals("a__literal__ b_c_d ***literal***; válido, también", text.text)
        assertEquals(2, text.spanStyles.size)
    }

    @Test
    fun dibujaTituloConPesoYSinTamanoDeFuente() = runComposeUiTest {
        var body by mutableStateOf(AgentChatStyle().body)
        setContent {
            val style = AgentChatStyle(
                title = TextStyle(fontWeight = FontWeight.Bold),
                body = body,
            )
            AgentChatDefaults.AssistantMessage(AgentChatItem.Assistant("# Título"), style)
        }
        onNodeWithText("Título").assertIsDisplayed()
        runOnIdle { body = TextStyle.Default }
        onNodeWithText("Título").assertIsDisplayed()
    }

    @Test
    fun dibujaListasYConservaTodasLasLineasDeLaCercaAbierta() = runComposeUiTest {
        val source = "# Título\n- **Elemento**\n2. _Segundo_\n\n```kt\n  uno()\n```\n\n  ~~~kt\n  dos()\n\n  tres()\n"
        setContent { AgentChatDefaults.AssistantMessage(AgentChatItem.Assistant(source), AgentChatStyle()) }
        listOf("Título", "•", "Elemento", "2.", "Segundo", "  uno()", "  ~~~kt\n  dos()\n\n  tres()\n")
            .forEach { onNodeWithText(it).assertIsDisplayed() }
    }

    @Test
    fun conservaLosBloquesDeUnaRespuestaLargaAlCambiarOtroContenido() = runComposeUiTest {
        val source = (1..240).joinToString("\n\n") { "Párrafo **$it**" }
        var draft by mutableStateOf("")
        setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BasicText(draft)
                AgentChatDefaults.AssistantMessage(AgentChatItem.Assistant(source), AgentChatStyle())
            }
        }
        onNodeWithText("Párrafo 1").assertIsDisplayed()
        onNodeWithText("Párrafo 240").assertExists()
        runOnIdle { draft = "Borrador nuevo" }
        onNodeWithText("Borrador nuevo").assertIsDisplayed()
        onNodeWithText("Párrafo 1").assertIsDisplayed()
        onNodeWithText("Párrafo 240").assertExists()
    }
}
