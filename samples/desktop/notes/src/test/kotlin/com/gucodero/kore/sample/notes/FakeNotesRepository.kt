package com.gucodero.kore.sample.notes

import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.sample.notes.domain.NotesRepository
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

internal class FakeNotesRepository(
    var items: List<Note> = listOf(Note(1, "Comprar pan"), Note(2, "Llamar a Ana")),
) : NotesRepository {
    var failLoad = false
    var addDelay = Duration.ZERO
    var addCalls = 0
        private set
    private var nextId = 3

    override suspend fun notes(): List<Note> {
        if (failLoad) error("sin conexión")
        return items
    }

    override suspend fun add(text: String): Note {
        addCalls++
        if (addDelay > Duration.ZERO) delay(addDelay) else yield()
        return Note(nextId++, text).also { items = items + it }
    }

    override suspend fun delete(id: Int) {
        items = items.filterNot { it.id == id }
    }
}
