package com.keltam.kore.sample.notes

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.domain.AddNoteParams
import com.keltam.kore.sample.notes.domain.AddNoteResult
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.sample.notes.domain.NoteAddLock
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AddNoteUCTest {
    @Test
    fun givenTextWithDifferentCaseAndSpaces_whenAdd_thenDoesNotWriteIt() = runTest {
        val original = Note(
            id = 1,
            text = " Comprar pan ",
        )
        val repository = FakeNotesRepository(items = listOf(element = original))
        val addNote = AddNoteUC(
            repository = repository,
            lock = NoteAddLock(),
        )

        val result = addNote(params = AddNoteParams(text = "  COMPRAR pan  "))

        assertEquals(
            expected = Output.Success(data = AddNoteResult.Duplicate(text = "COMPRAR pan")),
            actual = result,
        )
        assertEquals(
            expected = listOf(element = original),
            actual = repository.items,
        )
        assertEquals(
            expected = 0,
            actual = repository.addCalls,
        )
    }

    @Test
    fun givenTwoConcurrentAdds_whenTextsMatch_thenOnlyOneIsWritten() = runTest {
        val repository = FakeNotesRepository(items = emptyList())
        val lock = NoteAddLock()
        val addNote = AddNoteUC(
            repository = repository,
            lock = lock,
        )
        val addOtherNote = AddNoteUC(
            repository = repository,
            lock = lock,
        )

        val first = async { addNote(params = AddNoteParams(text = " Comprar pan ")) }
        val second = async { addOtherNote(params = AddNoteParams(text = "comprar pan")) }

        val note = Note(
            id = 3,
            text = " Comprar pan ",
        )
        assertEquals(
            expected = Output.Success(data = AddNoteResult.Added(note = note)),
            actual = first.await(),
        )
        assertEquals(
            expected = Output.Success(data = AddNoteResult.Duplicate(text = "comprar pan")),
            actual = second.await(),
        )
        assertEquals(
            expected = listOf(element = note),
            actual = repository.items,
        )
        assertEquals(
            expected = 1,
            actual = repository.addCalls,
        )
    }
}
