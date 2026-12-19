package com.keltam.kore.speech

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SpeechSessionTest {
    @Test
    fun givenUnReconocedorFalso_whenSeConfiguranCapacidades_thenExponeLosValoresSolicitados() {
        val defaults = FakeSpeechRecognizer()
        assertFalse(defaults.endsWithUtterance)
        assertFalse(defaults.replaysOverlap)
        assertEquals(SpeechPartialCadence.Live, defaults.partialCadence)

        val configured = FakeSpeechRecognizer(
            endsWithUtterance = true,
            replaysOverlap = true,
            partialCadence = SpeechPartialCadence.Chunked,
        )
        assertTrue(configured.endsWithUtterance)
        assertTrue(configured.replaysOverlap)
        assertEquals(SpeechPartialCadence.Chunked, configured.partialCadence)
    }

    @Test
    fun givenParcialRepetido_whenTerminaSinTexto_thenEmiteNoSpeechUnaVez() {
        val events = mutableListOf<SpeechEvent>()
        var finished = 0
        val session = SpeechSession({ events += it }, { finished++ })

        session.partial(" Hola ")
        session.partial("Hola")
        session.fail(SpeechError.NoSpeech)
        session.final("tardío")
        session.cancel()

        assertEquals(listOf(SpeechEvent.Partial("Hola"), SpeechEvent.Failure(SpeechError.NoSpeech)), events)
        assertEquals(1, finished)
    }

    @Test
    fun givenUnaSesionCancelada_whenElMotorEmiteEventosTardios_thenSeDescartan() {
        val events = mutableListOf<SpeechEvent>()
        var finished = 0
        val session = SpeechSession({ events += it }, { finished++ })

        session.cancel()
        session.partial("tardío")
        session.end()

        assertEquals(emptyList(), events)
        assertEquals(1, finished)
    }

    @Test
    fun givenEtiquetasBcp47Validas_whenSeValidan_thenSeAceptaSuSintaxis() {
        val tags = listOf(
            "es-PE",
            "zh-Hant-TW",
            "en-US-u-ca-gregory",
            "sr-Latn",
            "es-419",
            "de-1901",
            "sl-rozaj-biske",
            "zh-cmn-Hans-CN",
            "en-a-foo-b-bar-x-a",
            "x-kore-1",
            "I-KLINGON",
        )

        tags.forEach(::requireLanguageTag)
    }

    @Test
    fun givenEtiquetasBcp47Invalidas_whenSeIntentaEscuchar_thenSeRechazan() {
        val tags =
            listOf("", "en-u", "x", "en-x", "en-u-x-foo", "e-US", "en_US", "en--US", "en-US-Latn", "en-abcd12345")

        for (tag in tags) {
            assertFailsWith<IllegalArgumentException>("Etiqueta: '$tag'") { requireLanguageTag(tag) }
        }
    }

    @Test
    fun givenUnTurnoEnPausa_whenSeReanudaEnOtroIdioma_thenRecibeLaEtiquetaCompleta() = runTest {
        val fake = FakeSpeechRecognizer()
        val voice = VoiceModeController(fake, backgroundScope, {})

        voice.start("es")
        runCurrent()
        voice.pause()
        voice.resume("zh-Hant-TW")
        runCurrent()

        assertEquals(listOf("es", "zh-Hant-TW"), fake.languageTags)
    }

    @Test
    fun givenUnaFraseEnOtroIdioma_whenTerminaConUnConectorEspanol_thenAplicaElUmbralComun() {
        val silence = VoiceSilence()
        assertEquals(2.seconds, silence.after("via", "en-GB"))
        assertEquals(3.5.seconds, silence.after("y", "ES-MX"))
        assertEquals(2.seconds, silence.after("y", "en-GB"))
    }

    @Test
    fun givenUnMotorSinRespuestaAlParar_whenVenceLaEsperaFinal_thenDescartaElParcialYAvisaQuePuedeReintentar() =
        runTest {
            val fake = FakeSpeechRecognizer()
            val updates = mutableListOf<VoiceModeUpdate>()
            val voice = VoiceModeController(
                fake,
                backgroundScope,
                { updates += it },
                finalTimeout = 1.seconds,
            )
            voice.start("en")
            runCurrent()
            fake.emit(SpeechEvent.Listening)
            fake.emit(SpeechEvent.Partial("Hello"))
            runCurrent()

            val oldCallback = fake.captureCallback()
            advanceTimeBy(3_000)
            runCurrent()

            assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
            assertEquals("", voice.state.heard)
            assertEquals(VoiceModePhase.Listening, voice.state.phase)

            advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
            runCurrent()
            assertEquals(2, fake.listenCount)

            val updateCount = updates.size
            oldCallback(SpeechEvent.Final("Late"))
            runCurrent()

            assertEquals(updateCount, updates.size)
            assertEquals(emptyList(), updates.mapNotNull { it.utterance })
            assertEquals(1, fake.stopCount)
        }
}
