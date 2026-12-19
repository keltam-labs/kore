package com.keltam.kore.speech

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
        val text = "Saco harina del almacen".withDictation(spoken = "y amaso")

        // Assert
        assertEquals("Saco harina del almacen y amaso", text)
    }

    @Test
    fun givenUnCampoQueTerminaEnBlanco_whenSeDicta_thenConservaLosEspaciosYElSaltoDeLinea() {
        assertEquals("Ingredientes  harina", "Ingredientes  ".withDictation(spoken = "harina"))
        assertEquals("Ingredientes\nharina", "Ingredientes\n".withDictation(spoken = "harina"))
        assertEquals("\nharina", "\n".withDictation(spoken = "harina"))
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
    fun givenUnReconocedorSinSolapamiento_whenSeRepiteTexto_thenSeConservaLaRepeticion() {
        assertEquals("muy muy", continueSpeech("muy", "muy"))
        assertEquals(
            "Crea un contacto un contacto para hoy",
            continueSpeech("Crea un contacto", "un contacto para hoy"),
        )
        assertEquals("Crea el contacto el lunes", continueSpeech("Crea el contacto", "el lunes"))
    }

    @Test
    fun givenUnReconocedorConSolapamiento_whenSeRepiteTexto_thenSeQuitaLaCoincidencia() {
        assertEquals(
            "muy",
            continueSpeech(
                "muy",
                "muy",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            "Crea un contacto para hoy",
            continueSpeech(
                "Crea un contacto.",
                "un contacto para hoy",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            "Crea un contacto",
            continueSpeech(
                "Crea un contacto",
                "crea un contacto.",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            "Crea el contacto el lunes",
            continueSpeech(
                "Crea el contacto",
                "el lunes",
                replaysOverlap = true,
            ),
        )
    }
}
