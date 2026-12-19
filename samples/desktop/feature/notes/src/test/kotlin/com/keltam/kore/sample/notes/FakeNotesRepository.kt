package com.keltam.kore.sample.notes

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.sample.notes.domain.NotesRepository
import com.keltam.kore.sample.notes.domain.error.NotesError
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import kotlin.time.Duration

internal class FakeNotesRepository(
    var items: List<Note> = listOf(Note(1, "Comprar pan"), Note(2, "Llamar a Ana")),
) : NotesRepository {
    var failLoad = false
    var addDelay = Duration.ZERO
    var addCalls = 0
        private set
    private var nextId = 3

    override suspend fun notes(): Output<List<Note>, NotesError> = if (failLoad) {
        Output.Failure(NotesError(IllegalStateException("sin conexión")))
    } else {
        Output.Success(items)
    }

    override suspend fun add(text: String): Output<Note, NotesError> {
        addCalls++
        if (addDelay > Duration.ZERO) {
            delay(addDelay)
        } else {
            yield()
        }
        return Output.Success(Note(nextId++, text).also { items = items + it })
    }

    override suspend fun delete(id: Int): Output<Unit, NotesError> {
        items = items.filterNot { it.id == id }
        return Output.Success(Unit)
    }
}
