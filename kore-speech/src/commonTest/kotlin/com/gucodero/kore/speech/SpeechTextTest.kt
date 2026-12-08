package com.gucodero.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTextTest {

    @Test
    fun givenUnCampoVacio_whenSeDicta_thenElTextoEsLoDictado() {
        // Act
        val text = "".withDictation(spoken = " amaso veinte minutos ")

        // Assert
        assertEquals("amaso veinte minutos", text)
    }

    @Test
    fun givenUnCampoConTexto_whenSeDicta_thenLoDictadoVaAlFinalSeparadoPorUnEspacio() {
        // Act
        val text = "Saco harina del almacen  ".withDictation(spoken = "y amaso")

        // Assert
        assertEquals("Saco harina del almacen y amaso", text)
    }

    @Test
    fun givenUnCampoConTexto_whenElDictadoEstaVacio_thenElTextoNoCambia() {
        // Act
        val text = "Horneo a 180 grados ".withDictation(spoken = "  ")

        // Assert
        assertEquals("Horneo a 180 grados ", text)
    }

    @Test
    fun givenTramosConEspaciosYVacios_whenSeUnen_thenQuedaUnSoloTextoConUnEspacioEntreTramos() {
        // Act
        val text = joinSpeechParts(parts = listOf("saco harina", " y levadura", "", "  amaso "))

        // Assert
        assertEquals("saco harina y levadura amaso", text)
    }

    @Test
    fun givenLoOidoYUnaSesionNueva_whenSeContinua_thenSeConcatena() {
        // Act / Assert
        assertEquals("Crea un contacto para mi empresa", continueSpeech("Crea un contacto", "para mi empresa"))
        assertEquals("Crea un contacto", continueSpeech("", " Crea un contacto "))
        assertEquals("Crea un contacto", continueSpeech("Crea un contacto", ""))
    }

    @Test
    fun givenUnaSesionQueRepiteElFinalDeLaAnterior_whenSeContinua_thenNoDuplica() {
        // Act / Assert
        assertEquals("Crea un contacto para hoy", continueSpeech("Crea un contacto.", "un contacto para hoy"))
        assertEquals("Crea un contacto", continueSpeech("Crea un contacto", "crea un contacto."))
        assertEquals("Hola", continueSpeech("Hola", "hola"))
    }

    @Test
    fun givenUnaPalabraRepetidaAProposito_whenSeContinua_thenSeRespeta() {
        // Act / Assert
        assertEquals("Crea el contacto el lunes", continueSpeech("Crea el contacto", "el lunes"))
    }
}
