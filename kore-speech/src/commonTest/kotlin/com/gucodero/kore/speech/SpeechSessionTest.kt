package com.gucodero.kore.speech

import kotlinx.coroutines.flow.single
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SpeechSessionTest {
    @Test
    fun givenParcialRepetido_whenTerminaSinTexto_thenEmiteElUltimoParcialUnaVez() {
        val events = mutableListOf<SpeechEvent>()
        var finished = 0
        val session = SpeechSession({ events += it }, { finished++ })

        session.partial(" Hola ")
        session.partial("Hola")
        session.fail(SpeechError.NoSpeech)
        session.final("tardío")
        session.cancel()

        assertEquals(listOf(SpeechEvent.Partial("Hola"), SpeechEvent.Final("Hola")), events)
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
    fun givenLaFabricaBase_whenSeIntentaEscuchar_thenInformaElMotorAusente() = runTest {
        val recognizer = KoreSpeech.recognizer()
        val reason = SpeechUnavailableReason.BackendNotConfigured

        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())
        assertEquals(SpeechEvent.Failure(SpeechError.Unavailable(reason)), recognizer.listen("en-GB").single())
    }

    @Test
    fun givenEtiquetasBcp47Validas_whenSeIntentaEscuchar_thenSeAceptaSuSintaxis() = runTest {
        val recognizer = KoreSpeech.recognizer()
        val failure = SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.BackendNotConfigured))
        val tags = listOf(
            "es-PE", "zh-Hant-TW", "en-US-u-ca-gregory", "sr-Latn", "es-419", "de-1901", "sl-rozaj-biske",
            "zh-cmn-Hans-CN", "en-a-foo-b-bar-x-a", "x-kore-1", "I-KLINGON",
        )

        for (tag in tags) {
            assertEquals(failure, recognizer.listen(tag).single(), tag)
        }
    }

    @Test
    fun givenEtiquetasBcp47Invalidas_whenSeIntentaEscuchar_thenSeRechazan() {
        val recognizer = KoreSpeech.recognizer()
        val tags = listOf("", "en-u", "x", "en-x", "en-u-x-foo", "e-US", "en_US", "en--US", "en-US-Latn", "en-abcd12345")

        for (tag in tags) {
            assertFailsWith<IllegalArgumentException>("Etiqueta: '$tag'") { recognizer.listen(tag) }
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
    fun givenUnMotorSinRespuestaAlParar_whenVenceLaEsperaFinal_thenEntregaElParcialUnaVez() = runTest {
        val fake = FakeSpeechRecognizer()
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(fake, backgroundScope, { updates += it }, finalTimeout = 1.seconds)
        voice.start("en")
        runCurrent()
        fake.emit(SpeechEvent.Listening)
        fake.emit(SpeechEvent.Partial("Hello"))
        runCurrent()

        advanceTimeBy(3_001)
        fake.emit(SpeechEvent.Final("Late"))
        runCurrent()

        assertEquals(1, fake.stopCount)
        assertEquals(listOf("Hello"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, voice.state.phase)
    }
}
