package com.keltam.kore.sample.notes

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.domain.AddNoteParams
import com.keltam.kore.sample.notes.domain.AddNoteResult
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.NoteAddLock
import com.keltam.kore.sample.notes.domain.NotesRepository
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

class AddNoteUCTest {
    @Test
    fun givenTextWithDifferentCaseAndSpaces_whenAdd_thenDoesNotWriteIt() = runTest {
        val original = buildNote(text = " Buy bread ")
        val repository = mock<NotesRepository>()
        everySuspend { repository.notes() } returns Output.Success(data = listOf(element = original))
        val addNote = AddNoteUC(
            repository = repository,
            lock = NoteAddLock(),
        )

        val result = addNote(params = AddNoteParams(text = "  BUY bread  "))

        assertEquals(
            expected = Output.Success(data = AddNoteResult.Duplicate(text = "BUY bread")),
            actual = result,
        )
        verifySuspend(mode = VerifyMode.exhaustiveOrder) { repository.notes() }
    }

    @Test
    fun givenTwoConcurrentAdds_whenTextsMatch_thenOnlyOneIsWritten() = runTest {
        val note = buildNote(
            id = 3,
            text = " Buy bread ",
        )
        val repository = mock<NotesRepository>()
        var saved = false
        everySuspend { repository.notes() } calls {
            Output.Success(data = if (saved) listOf(element = note) else emptyList())
        }
        everySuspend { repository.add(text = note.text) } calls {
            yield()
            saved = true
            Output.Success(data = note)
        }
        val lock = NoteAddLock()
        val addNote = AddNoteUC(
            repository = repository,
            lock = lock,
        )
        val addOtherNote = AddNoteUC(
            repository = repository,
            lock = lock,
        )

        val first = async { addNote(params = AddNoteParams(text = " Buy bread ")) }
        val second = async { addOtherNote(params = AddNoteParams(text = "buy bread")) }

        assertEquals(
            expected = Output.Success(data = AddNoteResult.Added(note = note)),
            actual = first.await(),
        )
        assertEquals(
            expected = Output.Success(data = AddNoteResult.Duplicate(text = "buy bread")),
            actual = second.await(),
        )
        verifySuspend(mode = VerifyMode.exhaustiveOrder) {
            repository.notes()
            repository.add(text = note.text)
            repository.notes()
        }
    }
}
