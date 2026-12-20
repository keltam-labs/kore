package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
internal class DictationEditingTest : DictationFixture() {
    @Test
    fun givenDictation_whenToolbarCancels_thenRestoresField() = runTest {
        // Arrange
        var text = "Hello"
        val updates = mutableListOf<DictationUpdate>()
        val recognizer = FakeSpeechRecognizer()
        val controller = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { text },
            corrections = SpeechCorrections {
                it.replace(
                    oldValue = "World",
                    newValue = "world",
                )
            },
            onUpdate = { update ->
                updates += update
                update.text?.let { text = it }
            },
        )
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "world"))
        runCurrent()

        // Act
        controller.discard()
        runCurrent()

        // Assert
        assertEquals(
            expected = "Hello",
            actual = text,
        )
        assertFalse(actual = controller.state.isListening)
    }

    @Test
    fun givenExistingText_whenReceivingPartialAndFinalResults_thenAppendsDictationForReview() = runTest {
        // Arrange
        field = "Get flour,"
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
        val partialAudio = SpeechAudio(
            samples = shortArrayOf(10),
            sampleRate = 16_000,
        )
        val finalAudio = SpeechAudio(
            samples = shortArrayOf(10, -20),
            sampleRate = 16_000,
        )
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "knead for 20 minutes",
                audio = partialAudio,
            ),
        )
        recognizer.emit(
            event = SpeechEvent.Final(
                text = "knead for 20 minutes and bake",
                audio = finalAudio,
            ),
        )
        runCurrent()

        // Assert
        assertEquals(
            expected = "Get flour, knead for 20 minutes and bake",
            actual = field,
        )
        assertEquals(
            expected = partialAudio,
            actual = updates.single { it.state.heard == "knead for 20 minutes" }.audio,
        )
        val final = updates.single { it.isFinal }
        assertTrue(actual = final.needsReview)
        assertEquals(
            expected = finalAudio,
            actual = final.audio,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenDictation_whenUserTypes_thenRequestsFinalOnceAndKeepsSuffix() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Get flour"))
        runCurrent()

        // Act
        field = "Get flour, knead"
        controller.onUserTyped()
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Final(text = "Get flour and yeast"))
        runCurrent()

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = "Get flour and yeast, knead",
            actual = field,
        )
        assertFalse(
            actual = updates.single { it.isFinal }.needsReview,
            message = "Typing already started so skip review",
        )
    }

    @Test
    fun givenEditedDictation_whenFinalArrives_thenKeepsEdits() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Get flour"))
        runCurrent()

        // Act
        field = "Get flower"
        recognizer.emit(event = SpeechEvent.Final(text = "Get flour and yeast"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Get flower",
            actual = field,
        )
    }

    @Test
    fun givenCharacterLimit_whenDictationOverflows_thenTruncatesText() = runTest {
        // Arrange
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "en")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "knead twenty minutes"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "knead twen",
            actual = field,
        )
    }

    @Test
    fun givenLimitAndTypedSuffix_whenFinalArrives_thenTruncatesOnlyDictation() = runTest {
        field = "hey"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "en")
        runCurrent()

        field += " you"
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Partial(text = "h"))
        runCurrent()
        assertEquals(
            expected = "hey h you",
            actual = field,
        )

        recognizer.emit(event = SpeechEvent.Final(text = "hey world"))
        runCurrent()

        assertEquals(
            expected = "hey he you",
            actual = field,
        )
    }

    @Test
    fun givenTypedOverflow_whenFinalArrives_thenKeepsAllTypedText() = runTest {
        field = "hey"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "en")
        runCurrent()

        field += " you and everyone"
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Final(text = "hey world"))
        runCurrent()

        assertEquals(
            expected = "hey you and everyone",
            actual = field,
        )
    }

    @Test
    fun givenDictation_whenReceivingPartialsAndLevel_thenReplacesTextAndKeepsLevel() = runTest {
        // Arrange
        field = "Get flour,"
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = LEVEL))
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
        recognizer.emit(event = SpeechEvent.Partial(text = "knead for 20 minutes"))
        runCurrent()
        val afterPartials = controller.state
        recognizer.emit(event = SpeechEvent.Level(value = LEVEL / 2))
        runCurrent()

        // Assert
        assertEquals(
            expected = DictationState(
                isListening = true,
                level = LEVEL,
                heard = "knead for 20 minutes",
            ),
            actual = afterPartials,
        )
        assertEquals(
            expected = DictationState(
                isListening = true,
                level = LEVEL / 2,
                heard = "knead for 20 minutes",
            ),
            actual = controller.state,
        )
        assertEquals(
            expected = "Get flour, knead for 20 minutes",
            actual = field,
        )
    }

    @Test
    fun givenTranscript_whenNoSpeech_thenClearsPreviewAndKeepsDraft() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        // Assert
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = "knead",
            actual = field,
        )
        assertEquals(
            expected = null,
            actual = updates.last().error,
        )
    }

    @Test
    fun givenTranscript_whenToolbarDiscards_thenClearsPreviewAndRestoresField() = runTest {
        // Arrange
        field = "Get flour"
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "knead"))
        runCurrent()

        // Act
        controller.discard()

        // Assert
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = "Get flour",
            actual = field,
        )
    }

    @Test
    fun givenMisheardCommand_whenDictated_thenCorrectsOnlyCommand() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello World for Mary"))
        runCurrent()
        val partial = field
        val heard = controller.state.heard
        recognizer.emit(event = SpeechEvent.Final(text = "Hello World for Mary."))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Hello world for Mary",
            actual = partial,
        )
        assertEquals(
            expected = "Hello world for Mary",
            actual = heard,
        )
        assertEquals(
            expected = "Hello world for Mary.",
            actual = field,
        )
    }

    @Test
    fun givenExistingText_whenEmptyFinal_thenKeepsTextWithoutReview() = runTest {
        field = "Existing text"
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "  "))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Existing text",
            actual = final.text,
        )
        assertFalse(actual = final.needsReview)
    }

    @Test
    fun givenSpaceForSeparatorOnly_whenFinalArrives_thenSkipsReview() = runTest {
        field = "Hello"
        val controller = controller(maxLength = 6)
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "world"))
        runCurrent()

        assertFalse(actual = updates.filter { it.isFinal }.single().needsReview)
    }
}
