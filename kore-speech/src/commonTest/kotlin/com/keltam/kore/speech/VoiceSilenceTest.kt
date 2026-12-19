package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class VoiceSilenceTest {
    private val silence = VoiceSilence()

    @Test
    fun givenUnaFraseQueAcabaEnUnConector_whenSeCalculaLaEspera_thenEsMasLargaConOSinElPuntoDelReconocedor() {
        // Act / Assert
        val open = 3_500.milliseconds
        listOf(
            "Crea un contacto y",
            "Un pedido de",
            "Hazlo con",
            "Quiero el",
            "Una receta para",
            "Crea uno para.",
            "Mira,",
        ).forEach {
            text ->
            assertEquals(
                expected = open,
                actual = silence.after(
                    text = text,
                    languageTag = "es",
                ),
                message = text,
            )
        }
    }

    @Test
    fun givenUnaFraseClaramenteCerrada_whenSeCalculaLaEspera_thenEsMasCorta() {
        // Act / Assert
        val closed = 1_400.milliseconds
        listOf("¿Cuánto debo?", "Crea el contacto, gracias.", "Agrégalo por favor", "Eso es todo", "¡Listo!").forEach {
            text ->
            assertEquals(
                expected = closed,
                actual = silence.after(
                    text = text,
                    languageTag = "es",
                ),
                message = text,
            )
        }
    }

    @Test
    fun givenUnaFraseConPuntoFinalOSinTextoTodavia_whenSeCalculaLaEspera_thenEsLaBase() {
        // Act / Assert
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "Crea un contacto.",
                languageTag = "es",
            ),
            message = "El reconocedor pone el punto en cada borrador: no cierra nada",
        )
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "Crea un contacto",
                languageTag = "es",
            ),
        )
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "",
                languageTag = "es",
            ),
        )
    }

    @Test
    fun givenLaEsperaMasLarga_whenLaFraseQuedaAbierta_thenRespetaElTope() {
        // Arrange
        val longest = VoiceSilence(base = 5.seconds)

        // Act / Assert
        assertEquals(
            expected = VoiceSilence.MaxSilence,
            actual = longest.after(
                text = "Crea un contacto y",
                languageTag = "es",
            ),
        )
    }

    @Test
    fun givenCadaOpcionDelUsuario_whenSeEligePorSuNombre_thenSeGuardaYSeRecuperaYLoDesconocidoEsNormal() {
        // Act / Assert
        VoiceSilenceLength.entries.forEach {
            assertEquals(
                expected = it,
                actual = VoiceSilenceLength.fromName(name = it.name),
            )
        }
        assertEquals(
            expected = VoiceSilenceLength.Normal,
            actual = VoiceSilenceLength.fromName(name = null),
        )
        assertEquals(
            expected = VoiceSilenceLength.Normal,
            actual = VoiceSilenceLength.fromName(name = "Otra"),
        )
        assertTrue(actual = VoiceSilenceLength.Short.base < VoiceSilenceLength.Normal.base)
        assertTrue(actual = VoiceSilenceLength.Normal.base < VoiceSilenceLength.Long.base)
    }
}
