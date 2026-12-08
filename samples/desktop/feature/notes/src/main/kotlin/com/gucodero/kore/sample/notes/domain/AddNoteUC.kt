package com.gucodero.kore.sample.notes.domain

import com.gucodero.kore.Single
import com.gucodero.kore.UseCase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coordina la consulta y el alta entre las instancias del caso de uso. */
@Single
class NoteAddLock {
    internal val mutex = Mutex()
}

@UseCase
class AddNoteUC(private val repository: NotesRepository, private val lock: NoteAddLock) {

    suspend operator fun invoke(params: AddNoteParams): AddNoteResult = lock.mutex.withLock {
        val text = params.text.trim()
        if (repository.notes().any { it.text.trim().equals(text, ignoreCase = true) }) {
            AddNoteResult.Duplicate(text)
        } else {
            AddNoteResult.Added(repository.add(params.text))
        }
    }
}

data class AddNoteParams(val text: String)

sealed interface AddNoteResult {
    data class Added(val note: Note) : AddNoteResult
    data class Duplicate(val text: String) : AddNoteResult
}
