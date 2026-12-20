package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class VoiceSilenceTest {
    private val silence = VoiceSilence()

    @Test
    fun givenEnglishConnectors_whenComputingTimeout_thenWaitsLongerEvenWithPunctuation() {
        listOf("Add bread AND", "Send it to.", "Look for the", "Start with!", "I think um").forEach {
            text ->
            assertEquals(
                expected = 3_500.milliseconds,
                actual = silence.after(
                    text = text,
                    languageTag = "EN-us",
                ),
                message = text,
            )
        }
    }

    @Test
    fun givenEnglishClosings_whenComputingTimeout_thenWaitsLess() {
        listOf("That's all", "That’s it", "Nothing else").forEach {
            text ->
            assertEquals(
                expected = 1_400.milliseconds,
                actual = silence.after(
                    text = text,
                    languageTag = "en",
                ),
                message = text,
            )
        }
    }

    @Test
    fun givenAmbiguousEndings_whenComputingTimeout_thenUsesBase() {
        listOf("Could you please", "Add it please.", "Thanks", "Thank you.", "Show done").forEach {
            text ->
            assertEquals(
                expected = 2.seconds,
                actual = silence.after(
                    text = text,
                    languageTag = "en",
                ),
                message = text,
            )
        }
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "Podrías por favor",
                languageTag = "es-PE",
            ),
        )
    }

    @Test
    fun givenDifferentLanguages_whenComputingTimeout_thenOnlyUsesMatchingWords() {
        listOf("es-PE", "fr").forEach {
            tag ->
            assertEquals(
                expected = 2.seconds,
                actual = silence.after(
                    text = "Start with",
                    languageTag = tag,
                ),
            )
            assertEquals(
                expected = 2.seconds,
                actual = silence.after(
                    text = "That's all",
                    languageTag = tag,
                ),
            )
        }
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "Gracias",
                languageTag = "en-GB",
            ),
        )
        assertEquals(
            expected = 1_400.milliseconds,
            actual = silence.after(
                text = "Merci !",
                languageTag = "fr",
            ),
        )
        assertEquals(
            expected = 3_500.milliseconds,
            actual = silence.after(
                text = "Alors…",
                languageTag = "fr",
            ),
        )
    }

    @Test
    fun givenSpanishConnector_whenComputingTimeout_thenWaitsLongerEvenWithPeriod() {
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
    fun givenClearEnding_whenComputingTimeout_thenWaitsLess() {
        // Act / Assert
        val closed = 1_400.milliseconds
        listOf("¿Cuánto debo?", "Crea el contacto, gracias.", "Eso es todo", "¡Listo!").forEach {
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
    fun givenPeriodOrEmptyText_whenComputingTimeout_thenUsesBase() {
        // Act / Assert
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "Crea un contacto.",
                languageTag = "es",
            ),
            message = "The recognizer adds a period to every draft so it cannot signal completion",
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
    fun givenLongestTimeout_whenUtteranceIsOpen_thenCapsWait() {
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
    fun givenPresets_whenRestoringByName_thenRoundTripsAndDefaultsToNormal() {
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
            actual = VoiceSilenceLength.fromName(name = "Other"),
        )
        assertTrue(actual = VoiceSilenceLength.Short.base < VoiceSilenceLength.Normal.base)
        assertTrue(actual = VoiceSilenceLength.Normal.base < VoiceSilenceLength.Long.base)
    }
}
