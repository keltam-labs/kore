package com.keltam.kore.speech.whisper

import kotlin.test.Test
import kotlin.test.assertEquals

class WhisperTextTest {
    @Test
    fun givenSegmentosConEspacioAlInicio_whenSeLimpia_thenQuedaElTextoSinEspaciosDeMas() {
        // Act
        val result = WhisperText.clean(raw = " Saco la harina.  Luego amaso   diez minutos.")

        // Assert
        assertEquals(
            expected = "Saco la harina. Luego amaso diez minutos.",
            actual = result,
        )
    }

    @Test
    fun givenMarcasDeSonidos_whenSeLimpia_thenLasQuita() {
        // Act
        val result = WhisperText.clean(raw = "[música] Pongo el horno (risas) a 180 grados *aplausos* ♪♪")

        // Assert
        assertEquals(
            expected = "Pongo el horno a 180 grados",
            actual = result,
        )
    }

    @Test
    fun givenSoloAudioEnBlanco_whenSeLimpia_thenQuedaVacio() {
        // Act / Assert
        assertEquals(
            expected = "",
            actual = WhisperText.clean(raw = " [BLANK_AUDIO]"),
        )
        assertEquals(
            expected = "",
            actual = WhisperText.clean(raw = "(Música)"),
        )
    }

    @Test
    fun givenUnaMarcaAntesDeLaPuntuacion_whenSeLimpia_thenNoDejaElEspacioAntesDeLaComa() {
        // Act
        val result = WhisperText.clean(raw = "Mezclo [inaudible], y horneo (pausa).")

        // Assert
        assertEquals(
            expected = "Mezclo, y horneo.",
            actual = result,
        )
    }

    @Test
    fun givenPuntuacionSueltaAlEmpezar_whenSeLimpia_thenLaQuitaYConservaLosSignosDeApertura() {
        // Act / Assert
        assertEquals(
            expected = "¿Cuánto horneo?",
            actual = WhisperText.clean(raw = "(risas). ¿Cuánto horneo?"),
        )
        assertEquals(
            expected = "¡Listo!",
            actual = WhisperText.clean(raw = "¡Listo!"),
        )
    }

    @Test
    fun givenLaFraseDeSubtitulosQueWhisperInventa_whenSeLimpia_thenLaQuita() {
        // Act / Assert
        assertEquals(
            expected = "",
            actual = WhisperText.clean(raw = " Subtítulos realizados por la comunidad de Amara.org"),
        )
        assertEquals(
            expected = "Corto la masa.",
            actual = WhisperText.clean(raw = "Corto la masa. Subtitulos por la comunidad de amara.org"),
        )
    }

    @Test
    fun givenTildesYEnie_whenSeLimpia_thenSeConservan() {
        // Act / Assert
        assertEquals(
            expected = "Añado azúcar al Ñandú.",
            actual = WhisperText.clean(raw = "Añado azúcar al Ñandú."),
        )
    }

    @Test
    fun givenWhisperCopiandoLaPista_whenLlegaCasiNadaDeAudio_thenNoQuedaComoDictado() {
        // Act / Assert
        assertEquals(
            expected = "",
            actual = WhisperText.withoutHintEcho(
                text = "Crea una cotización, un comprobante, una receta.",
                hint = HINT,
            ),
        )
    }

    @Test
    fun givenUnComandoCortoQueTambienEstaEnLaPista_whenSeDijoDeVerdad_thenSeConserva() {
        // Act / Assert
        assertEquals(
            expected = "Crea un contacto.",
            actual = WhisperText.withoutHintEcho(
                text = "Crea un contacto.",
                hint = HINT,
            ),
        )
        assertEquals(
            expected = "Crea un contacto para mi empresa hoy.",
            actual = WhisperText.withoutHintEcho(
                text = "Crea un contacto para mi empresa hoy.",
                hint = HINT,
            ),
        )
    }

    @Test
    fun givenCoincidenciaParcialDePalabras_whenSeComparaConLaPista_thenConservaElDictado() {
        val text = "Crea una orden de compra"
        assertEquals(
            expected = text,
            actual = WhisperText.withoutHintEcho(
                text = text,
                hint = "Crea una orden de compras",
            ),
        )
        assertEquals(
            expected = text,
            actual = WhisperText.withoutHintEcho(
                text = text,
                hint = "Recrea una orden de compra",
            ),
        )
        assertEquals(
            expected = "",
            actual = WhisperText.withoutHintEcho(
                text = text,
                hint = "Por favor, crea una orden de compra hoy",
            ),
        )
    }

    private companion object {
        /** Una pista de Whisper como la de una app: frases como las que se dicen. */
        const val HINT =
            "Crea un contacto. Créame un proveedor. Crea una cotización, un comprobante, una receta y una " +
                "orden de producción. Almacén, inventario, ventas y compras."
    }
}
