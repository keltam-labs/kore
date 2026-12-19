package com.keltam.kore.speech.whisper

import kotlin.test.Test
import kotlin.test.assertEquals

class WhisperTextTest {
    @Test
    fun givenSegmentosConEspacioAlInicio_whenSeLimpia_thenQuedaElTextoSinEspaciosDeMas() {
        // Act
        val result = WhisperText.clean(" Saco la harina.  Luego amaso   diez minutos.")

        // Assert
        assertEquals("Saco la harina. Luego amaso diez minutos.", result)
    }

    @Test
    fun givenMarcasDeSonidos_whenSeLimpia_thenLasQuita() {
        // Act
        val result = WhisperText.clean("[música] Pongo el horno (risas) a 180 grados *aplausos* ♪♪")

        // Assert
        assertEquals("Pongo el horno a 180 grados", result)
    }

    @Test
    fun givenSoloAudioEnBlanco_whenSeLimpia_thenQuedaVacio() {
        // Act / Assert
        assertEquals("", WhisperText.clean(" [BLANK_AUDIO]"))
        assertEquals("", WhisperText.clean("(Música)"))
    }

    @Test
    fun givenUnaMarcaAntesDeLaPuntuacion_whenSeLimpia_thenNoDejaElEspacioAntesDeLaComa() {
        // Act
        val result = WhisperText.clean("Mezclo [inaudible], y horneo (pausa).")

        // Assert
        assertEquals("Mezclo, y horneo.", result)
    }

    @Test
    fun givenPuntuacionSueltaAlEmpezar_whenSeLimpia_thenLaQuitaYConservaLosSignosDeApertura() {
        // Act / Assert
        assertEquals("¿Cuánto horneo?", WhisperText.clean("(risas). ¿Cuánto horneo?"))
        assertEquals("¡Listo!", WhisperText.clean("¡Listo!"))
    }

    @Test
    fun givenLaFraseDeSubtitulosQueWhisperInventa_whenSeLimpia_thenLaQuita() {
        // Act / Assert
        assertEquals("", WhisperText.clean(" Subtítulos realizados por la comunidad de Amara.org"))
        assertEquals("Corto la masa.", WhisperText.clean("Corto la masa. Subtitulos por la comunidad de amara.org"))
    }

    @Test
    fun givenTildesYEnie_whenSeLimpia_thenSeConservan() {
        // Act / Assert
        assertEquals("Añado azúcar al Ñandú.", WhisperText.clean("Añado azúcar al Ñandú."))
    }

    @Test
    fun givenWhisperCopiandoLaPista_whenLlegaCasiNadaDeAudio_thenNoQuedaComoDictado() {
        // Act / Assert
        assertEquals("", WhisperText.withoutHintEcho("Crea una cotización, un comprobante, una receta.", HINT))
    }

    @Test
    fun givenUnComandoCortoQueTambienEstaEnLaPista_whenSeDijoDeVerdad_thenSeConserva() {
        // Act / Assert
        assertEquals("Crea un contacto.", WhisperText.withoutHintEcho("Crea un contacto.", HINT))
        assertEquals(
            "Crea un contacto para mi empresa hoy.",
            WhisperText.withoutHintEcho("Crea un contacto para mi empresa hoy.", HINT),
        )
    }

    @Test
    fun givenCoincidenciaParcialDePalabras_whenSeComparaConLaPista_thenConservaElDictado() {
        val text = "Crea una orden de compra"
        assertEquals(text, WhisperText.withoutHintEcho(text, "Crea una orden de compras"))
        assertEquals(text, WhisperText.withoutHintEcho(text, "Recrea una orden de compra"))
        assertEquals("", WhisperText.withoutHintEcho(text, "Por favor, crea una orden de compra hoy"))
    }

    private companion object {
        /** Una pista de Whisper como la de una app: frases como las que se dicen. */
        const val HINT =
            "Crea un contacto. Créame un proveedor. Crea una cotización, un comprobante, una receta y una " +
                "orden de producción. Almacén, inventario, ventas y compras."
    }
}
