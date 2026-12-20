package com.keltam.kore.speech.whisper

import kotlin.test.Test
import kotlin.test.assertEquals

class WhisperTextTest {
    @Test
    fun givenEnglishSpeech_whenCleaning_thenKeepsContractionsAndRemovesNoiseAndCredits() {
        assertEquals(
            expected = "What's next? Let's go!",
            actual = WhisperText.clean(
                raw = "[music] . What's next (laughter)?  Let's go! Subtitles by the Amara.org community.",
                language = "en",
            ),
        )
    }

    @Test
    fun givenEnglishVideoText_whenCleaning_thenDiscardsOnlyStandalonePhrases() {
        listOf(
            "[music] Thanks for watching!",
            "Thank you for watching.",
            " PLEASE   SUBSCRIBE ",
            "Subtitles by Jane Doe",
            "Subtitles by Team 42.",
            "Subtitles by Amara.org.",
        ).forEach {
            text ->
            assertEquals(
                expected = "",
                actual = WhisperText.clean(
                    raw = text,
                    language = "en",
                ),
                message = text,
            )
        }
    }

    @Test
    fun givenPossibleSpeech_whenCleaning_thenKeepsThanksAndCommands() {
        listOf(
            "Thank you.",
            "Thanks!",
            "Please subscribe me to alerts.",
            "Thank you for watching my dog.",
            "Write Thanks for watching!",
            "Show subtitles by Jane Doe.",
            "Subtitles by Jane. Add bread.",
        ).forEach {
            text ->
            assertEquals(
                expected = text,
                actual = WhisperText.clean(
                    raw = text,
                    language = "en",
                ),
            )
        }
        assertEquals(
            expected = "Please subscribe",
            actual = WhisperText.clean(
                raw = "Please subscribe",
                language = "es",
            ),
        )
    }

    @Test
    fun givenOtherLanguages_whenCleaning_thenKeepsTheOriginalSubtitleFilter() {
        val english = "Subtitles by the Amara.org community"
        assertEquals(
            expected = english,
            actual = WhisperText.clean(
                raw = english,
                language = "fr",
            ),
        )
        assertEquals(
            expected = "",
            actual = WhisperText.clean(
                raw = "Subtítulos realizados por la comunidad de Amara.org",
                language = "fr",
            ),
        )
    }

    @Test
    fun givenEnglishHint_whenComparingEcho_thenKeepsOnlyTheShortCommand() {
        val hint = "Create a contact and add a reminder."
        assertEquals(
            expected = "",
            actual = WhisperText.withoutHintEcho(
                text = "Create a contact and add a reminder!",
                hint = hint,
            ),
        )
        assertEquals(
            expected = "Create a contact",
            actual = WhisperText.withoutHintEcho(
                text = "Create a contact",
                hint = hint,
            ),
        )
    }

    @Test
    fun givenPaddedSegments_whenCleaning_thenRemovesExtraSpaces() {
        // Act
        val result = WhisperText.clean(
            raw = " Saco la harina.  Luego amaso   diez minutos.",
            language = "es",
        )

        // Assert
        assertEquals(
            expected = "Saco la harina. Luego amaso diez minutos.",
            actual = result,
        )
    }

    @Test
    fun givenSoundMarkers_whenCleaning_thenRemovesMarkers() {
        // Act
        val result = WhisperText.clean(
            raw = "[música] Pongo el horno (risas) a 180 grados *aplausos* ♪♪",
            language = "es",
        )

        // Assert
        assertEquals(
            expected = "Pongo el horno a 180 grados",
            actual = result,
        )
    }

    @Test
    fun givenBlankAudio_whenCleaning_thenReturnsEmptyText() {
        // Act / Assert
        assertEquals(
            expected = "",
            actual = WhisperText.clean(
                raw = " [BLANK_AUDIO]",
                language = "es",
            ),
        )
        assertEquals(
            expected = "",
            actual = WhisperText.clean(
                raw = "(Música)",
                language = "es",
            ),
        )
    }

    @Test
    fun givenMarkerBeforeComma_whenCleaning_thenRemovesSpaceBeforeComma() {
        // Act
        val result = WhisperText.clean(
            raw = "Mezclo [inaudible], y horneo (pausa).",
            language = "es",
        )

        // Assert
        assertEquals(
            expected = "Mezclo, y horneo.",
            actual = result,
        )
    }

    @Test
    fun givenLeadingPunctuation_whenCleaning_thenPreservesSpanishOpeningMarks() {
        // Act / Assert
        assertEquals(
            expected = "¿Cuánto horneo?",
            actual = WhisperText.clean(
                raw = "(risas). ¿Cuánto horneo?",
                language = "es",
            ),
        )
        assertEquals(
            expected = "¡Listo!",
            actual = WhisperText.clean(
                raw = "¡Listo!",
                language = "es",
            ),
        )
    }

    @Test
    fun givenHallucinatedSpanishSubtitleCredit_whenCleaning_thenRemovesCredit() {
        // Act / Assert
        assertEquals(
            expected = "",
            actual = WhisperText.clean(
                raw = " Subtítulos realizados por la comunidad de Amara.org",
                language = "es",
            ),
        )
        assertEquals(
            expected = "Corto la masa.",
            actual = WhisperText.clean(
                raw = "Corto la masa. Subtitulos por la comunidad de amara.org",
                language = "es",
            ),
        )
    }

    @Test
    fun givenSpanishAccentsAndEnye_whenCleaning_thenPreservesLetters() {
        // Act / Assert
        assertEquals(
            expected = "Añado azúcar al Ñandú.",
            actual = WhisperText.clean(
                raw = "Añado azúcar al Ñandú.",
                language = "es",
            ),
        )
    }

    @Test
    fun givenWhisperEchoingHint_whenAudioIsQuiet_thenDiscardsEcho() {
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
    fun givenShortCommandInHint_whenSpoken_thenPreservesCommand() {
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
    fun givenPartialWordOverlap_whenComparingHint_thenKeepsDictation() {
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
        /** Typical app hint with phrases users might say. */
        const val HINT =
            "Crea un contacto. Créame un proveedor. Crea una cotización, un comprobante, una receta y una " +
                "orden de producción. Almacén, inventario, ventas y compras."
    }
}
