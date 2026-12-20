package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTextTest {
    @Test
    fun givenEmptyField_whenDictating_thenUsesDictatedText() {
        // Act
        val text = "".withDictation(spoken = " knead twenty minutes ")

        // Assert
        assertEquals(
            expected = "knead twenty minutes",
            actual = text,
        )
    }

    @Test
    fun givenExistingText_whenDictating_thenAppendsWithSpace() {
        // Act
        val text = "Get flour from storage".withDictation(spoken = "y knead")

        // Assert
        assertEquals(
            expected = "Get flour from storage y knead",
            actual = text,
        )
    }

    @Test
    fun givenTrailingWhitespace_whenDictating_thenPreservesSpacesAndNewline() {
        assertEquals(
            expected = "Ingredients  flour",
            actual = "Ingredients  ".withDictation(spoken = "flour"),
        )
        assertEquals(
            expected = "Ingredients\nflour",
            actual = "Ingredients\n".withDictation(spoken = "flour"),
        )
        assertEquals(
            expected = "\nflour",
            actual = "\n".withDictation(spoken = "flour"),
        )
    }

    @Test
    fun givenExistingText_whenDictationIsEmpty_thenKeepsText() {
        // Act
        val text = "Bake at 180 degrees ".withDictation(spoken = "  ")

        // Assert
        assertEquals(
            expected = "Bake at 180 degrees ",
            actual = text,
        )
    }

    @Test
    fun givenBlankAndPaddedSegments_whenJoining_thenSeparatesWithSingleSpaces() {
        // Act
        val text = joinSpeechParts(parts = listOf("get flour", " and yeast", "", "  knead "))

        // Assert
        assertEquals(
            expected = "get flour and yeast knead",
            actual = text,
        )
    }

    @Test
    fun givenPreviousTranscript_whenContinuingSession_thenConcatenatesText() {
        // Act / Assert
        assertEquals(
            expected = "Create a contact for my company",
            actual = continueSpeech(
                carried = "Create a contact",
                next = "for my company",
            ),
        )
        assertEquals(
            expected = "Create a contact",
            actual = continueSpeech(
                carried = "",
                next = " Create a contact ",
            ),
        )
        assertEquals(
            expected = "Create a contact",
            actual = continueSpeech(
                carried = "Create a contact",
                next = "",
            ),
        )
    }

    @Test
    fun givenNoOverlap_whenRepeatingText_thenKeepsRepetition() {
        assertEquals(
            expected = "very very",
            actual = continueSpeech(
                carried = "very",
                next = "very",
            ),
        )
        assertEquals(
            expected = "Create a contact a contact for today",
            actual = continueSpeech(
                carried = "Create a contact",
                next = "a contact for today",
            ),
        )
        assertEquals(
            expected = "Create the contact on Monday",
            actual = continueSpeech(
                carried = "Create the contact",
                next = "on Monday",
            ),
        )
    }

    @Test
    fun givenOverlap_whenRepeatingText_thenRemovesOverlap() {
        assertEquals(
            expected = "very",
            actual = continueSpeech(
                carried = "very",
                next = "very",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Create a contact for today",
            actual = continueSpeech(
                carried = "Create a contact.",
                next = "a contact for today",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Create a contact",
            actual = continueSpeech(
                carried = "Create a contact",
                next = "create a contact.",
                replaysOverlap = true,
            ),
        )
        assertEquals(
            expected = "Create the contact on Monday",
            actual = continueSpeech(
                carried = "Create the contact",
                next = "on Monday",
                replaysOverlap = true,
            ),
        )
    }
}
