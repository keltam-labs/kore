package com.gucodero.kore.sample.notes

import com.gucodero.kore.output.Output
import com.gucodero.kore.sample.notes.domain.AddNoteParams
import com.gucodero.kore.sample.notes.domain.AddNoteResult
import com.gucodero.kore.sample.notes.domain.AddNoteUC
import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.sample.notes.domain.NoteAddLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class AddNoteUCTest {

    @Test
    fun givenTextWithDifferentCaseAndSpaces_whenAdd_thenDoesNotWriteIt() = runTest {
        val original = Note(1, " Comprar pan ")
        val repository = FakeNotesRepository(listOf(original))
        val addNote = AddNoteUC(repository, NoteAddLock())

        val result = addNote(AddNoteParams("  COMPRAR pan  "))

        assertEquals(Output.Success(AddNoteResult.Duplicate("COMPRAR pan")), result)
        assertEquals(listOf(original), repository.items)
        assertEquals(0, repository.addCalls)
    }

    @Test
    fun givenTwoConcurrentAdds_whenTextsMatch_thenOnlyOneIsWritten() = runTest {
        val repository = FakeNotesRepository(emptyList())
        val lock = NoteAddLock()
        val addNote = AddNoteUC(repository, lock)
        val addOtherNote = AddNoteUC(repository, lock)

        val first = async { addNote(AddNoteParams(" Comprar pan ")) }
        val second = async { addOtherNote(AddNoteParams("comprar pan")) }

        val note = Note(3, " Comprar pan ")
        assertEquals(Output.Success(AddNoteResult.Added(note)), first.await())
        assertEquals(Output.Success(AddNoteResult.Duplicate("comprar pan")), second.await())
        assertEquals(listOf(note), repository.items)
        assertEquals(1, repository.addCalls)
    }
}
