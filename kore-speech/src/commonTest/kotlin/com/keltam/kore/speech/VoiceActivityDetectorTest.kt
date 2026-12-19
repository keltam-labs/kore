package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceActivityDetectorTest {
    @Test
    fun givenRuidoDeFondoParejo_whenLleganSusBloques_thenNingunoEsVoz() {
        // Arrange
        val detector = VoiceActivityDetector()

        // Act
        val results = List(50) { detector.isVoice(level = 0.03f) }

        // Assert
        assertTrue(results.none { it })
        assertEquals(0.03f, detector.noiseFloor)
    }

    @Test
    fun givenRuidoDeFondo_whenAlguienHabla_thenSuVozCuentaDesdeElSegundoBloqueYAlCallarDejaDeContar() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(10) { detector.isVoice(level = 0.03f) }

        // Act
        val speaking = List(10) { detector.isVoice(level = 0.4f) }
        val floorWhileSpeaking = checkNotNull(detector.noiseFloor)
        val quiet = detector.isVoice(level = 0.03f)

        // Assert
        assertFalse(speaking.first(), "un bloque suelto no es voz")
        assertTrue(speaking.drop(1).all { it })
        assertFalse(quiet)
        // la pausa baja el ruido de fondo rápido
        assertTrue(checkNotNull(detector.noiseFloor) < floorWhileSpeaking)
    }

    @Test
    fun givenRuidoDeOficinaConPicosSueltos_whenLleganSusBloques_thenNingunPicoEsVoz() {
        // Arrange: el ruido de un MacBook en una oficina, medido (nivel = RMS x 4), con picos de un bloque
        val detector = VoiceActivityDetector(
            minLevel = 0.04f,
            ratio = 2f,
        )
        val office =
            listOf(0.016f, 0.005f, 0.031f, 0.027f, 0.028f, 0.051f, 0.039f, 0.020f, 0.018f, 0.034f, 0.043f, 0.029f)

        // Act
        val results = (office + office + office).map { detector.isVoice(level = it) }

        // Assert
        assertTrue(results.none { it })
    }

    @Test
    fun givenUnEquipoMuySilencioso_whenLlegaAlgoApenasMasFuerte_thenNoEsVozPorDebajoDelMinimo() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(5) { detector.isVoice(level = 0.001f) }

        // Act
        val belowMinimum = List(3) { detector.isVoice(level = 0.05f) }
        detector.isVoice(level = VoiceActivityDetector.MIN_VOICE_LEVEL)
        val atMinimum = detector.isVoice(level = VoiceActivityDetector.MIN_VOICE_LEVEL)

        // Assert
        assertTrue(belowMinimum.none { it }, "50 veces el ruido, pero bajo el mínimo de voz")
        assertTrue(atMinimum)
    }

    @Test
    fun givenUnaFraseLarga_whenSeHablaSinPausas_thenElRuidoDeFondoSubeDespacioYLaVozSigueContando() {
        // Arrange
        val detector = VoiceActivityDetector()
        detector.isVoice(level = 0.02f)

        // Act: 3 s de voz pareja, en bloques de 100 ms
        val results = List(30) { detector.isVoice(level = 0.3f) }

        // Assert
        assertTrue(results.drop(1).all { it })
        assertTrue(checkNotNull(detector.noiseFloor) < 0.3f / VoiceActivityDetector.VOICE_RATIO)
    }

    @Test
    fun givenUnaFraseLargaConVozBaja_whenNuncaHaySilencio_thenLaVozNoSubeElUmbralHastaDejarDeContar() {
        // Arrange
        val detector = VoiceActivityDetector(
            minLevel = 0.05f,
            ratio = 2f,
        )
        repeat(10) { detector.isVoice(level = 0.03f) }

        // Act: 10 s de voz pareja, sin un respiro, apenas sobre el umbral
        val results = List(100) { detector.isVoice(level = 0.09f) }

        // Assert
        assertTrue(results.drop(1).all { it }, "con la subida de antes (1 % por bloque) dejaba de contar a los ~3 s")
    }

    @Test
    fun givenUnPrimerBloqueMuyBajo_whenSigueElRuidoReal_thenElRuidoDeFondoLoAlcanzaEnMedioSegundo() {
        // Arrange
        val detector = VoiceActivityDetector()
        detector.isVoice(level = 0.002f)

        // Act
        repeat(VoiceActivityDetector.CALIBRATION_BLOCKS - 1) { detector.isVoice(level = 0.03f) }

        // Assert
        assertTrue(checkNotNull(detector.noiseFloor) > 0.015f)
    }

    @Test
    fun givenElRuidoYaMedido_whenElMicrofonoSeReabreConAlguienHablando_thenLoSigueContandoComoVoz() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(10) { detector.isVoice(level = 0.03f) }

        // Act
        detector.recalibrate()
        val results = List(3) { detector.isVoice(level = 0.4f) }

        // Assert
        assertTrue(results.drop(1).all { it })
        assertTrue(checkNotNull(detector.noiseFloor) < 0.05f)
    }

    @Test
    fun givenElPrimerBloque_whenLlega_thenSoloMideElRuidoDeFondo() {
        // Arrange
        val detector = VoiceActivityDetector()

        // Act / Assert
        assertFalse(detector.isVoice(level = 0.5f))
        assertEquals(0.5f, detector.noiseFloor)
    }
}
