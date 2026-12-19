package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTextTest {
    @Test
    fun givenUnCampoVacio_whenSeDicta_thenElTextoEsLoDictado() {
        // Act
        val text = "".withDictation(spoken = " amaso veinte minutos ")

        // Assert
        assertEquals(
            expected = "amaso veinte minutos",
            actual = text,
        )
    }

    @Test
    fun givenUnCampoConTexto_whenSeDicta_thenLoDictadoVaAlFinalSeparadoPorUnEspacio() {
        // Act
        val text = "Saco harina del almacen".withDictation(spoken = "y amaso")

        // Assert
        assertEquals(
            expected = "Saco harina del almacen y amaso",
            actual = text,
        )
    }

    @Test
    fun givenUnCampoQueTerminaEnBlanco_whenSeDicta_thenConservaLosEspaciosYElSaltoDeLinea() {
        assertEquals(
            expected = "Ingredientes  harina",
            actual = "Ingredientes  ".withDictation(spoken = "harina"),
        )
        assertEquals(
            expected = "Ingredientes\nharina",
            actual = "Ingredientes\n".withDictation(spoken = "harina"),
        )
        assertEquals(
            expected = "\nharina",
            actual = "\n".withDictation(spoken = "harina"),
        )
    }

    @Test
    fun givenUnCampoConTexto_whenElDictadoEstaVacio_thenElTextoNoCambia() {
        // Act
        val text = "Horneo a 180 grados ".withDictation(spoken = "  ")

        // Assert
        assertEquals(
            expected = "Horneo a 180 grados ",
            actual = text,
        )
    }

    @Test
    fun givenTramosConEspaciosYVacios_whenSeUnen_thenQuedaUnSoloTextoConUnEspacioEntreTramos() {
        // Act
        val text = joinSpeechParts(parts = listOf("saco harina", " y levadura", "", "  amaso "))

        // Assert
        assertEquals(
            expected = "saco harina y levadura amaso",
            actual = text,
        )
    }

    @Test
    fun givenLoOidoYUnaSesionNueva_whenSeContinua_thenSeConcatena() {
        // Act / Assert
        assertEquals(
            expected = "Crea un contacto para mi empresa",
            actual = continueSpeech(
                carried = "Crea un contacto",
                next = "para mi empresa",
            ),
        )
        assertEquals(
            expected = "Crea un contacto",
            actual = continueSpeech(
                carried = "",
                next = " Crea un contacto ",
            ),
        )
        assertEquals(
            expected = "Crea un contacto",
            actual = continueSpeech(
                carried = "Crea un contacto",
                next = "",
            ),
        )
    }

    @Test
    fun givenUnReconocedorSinSolapamiento_whenSeRepiteTexto_thenSeConservaLaRepeticion() {
        assertEquals(
            expected = "muy muy",
            actual = continueSpeech(
                carried = "muy",
                next = "muy",
            ),
        )
        assertEquals(
            expected = "Crea un contacto un contacto para hoy",
            actual = continueSpeech(
                carried = "Crea un contacto",
                next = "un contacto para hoy",
            ),
        )
        assertEquals(
            expected = "Crea el contacto el lunes",
            actual = continueSpeech(
                carried = "Crea el contacto",
                next = "el lunes",
            ),
        )
    }

    @Test
    fun givenUnReconocedorConSolapamiento_whenSeRepiteTexto_thenSeQuitaLaCoincidencia() {
        assertEquals(
            expected = "muy",
            actual = continueSpeech(
                carried = "muy",
                next = "muy",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Crea un contacto para hoy",
            actual = continueSpeech(
                carried = "Crea un contacto.",
                next = "un contacto para hoy",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Crea un contacto",
            actual = continueSpeech(
                carried = "Crea un contacto",
                next = "crea un contacto.",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Crea el contacto el lunes",
            actual = continueSpeech(
                carried = "Crea el contacto",
                next = "el lunes",
                replaysOverlap = true,
            ),
        )
    }
}
