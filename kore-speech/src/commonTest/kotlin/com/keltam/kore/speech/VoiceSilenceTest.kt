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
                open,
                silence.after(
                    text,
                    languageTag = "es",
                ),
                text,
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
                closed,
                silence.after(
                    text,
                    languageTag = "es",
                ),
                text,
            )
        }
    }

    @Test
    fun givenUnaFraseConPuntoFinalOSinTextoTodavia_whenSeCalculaLaEspera_thenEsLaBase() {
        // Act / Assert
        assertEquals(
            2.seconds,
            silence.after(
                "Crea un contacto.",
                languageTag = "es",
            ),
            "El reconocedor pone el punto en cada borrador: no cierra nada",
        )
        assertEquals(
            2.seconds,
            silence.after(
                "Crea un contacto",
                languageTag = "es",
            ),
        )
        assertEquals(
            2.seconds,
            silence.after(
                "",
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
            VoiceSilence.MaxSilence,
            longest.after(
                "Crea un contacto y",
                languageTag = "es",
            ),
        )
    }

    @Test
    fun givenCadaOpcionDelUsuario_whenSeEligePorSuNombre_thenSeGuardaYSeRecuperaYLoDesconocidoEsNormal() {
        // Act / Assert
        VoiceSilenceLength.entries.forEach { assertEquals(it, VoiceSilenceLength.fromName(it.name)) }
        assertEquals(VoiceSilenceLength.Normal, VoiceSilenceLength.fromName(null))
        assertEquals(VoiceSilenceLength.Normal, VoiceSilenceLength.fromName("Otra"))
        assertTrue(VoiceSilenceLength.Short.base < VoiceSilenceLength.Normal.base)
        assertTrue(VoiceSilenceLength.Normal.base < VoiceSilenceLength.Long.base)
    }
}
