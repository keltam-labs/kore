package com.keltam.kore.sample.notes.domain

import com.keltam.kore.Single
import com.keltam.kore.UseCase
import com.keltam.kore.output.Output
import com.keltam.kore.output.flatMap
import com.keltam.kore.output.map
import com.keltam.kore.sample.notes.domain.error.NotesError
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coordina la consulta y el alta entre las instancias del caso de uso. */
@Single
class NoteAddLock {
    internal val mutex = Mutex()
}

@UseCase
class AddNoteUC(
    private val repository: NotesRepository,
    private val lock: NoteAddLock,
) {
    suspend operator fun invoke(params: AddNoteParams): Output<AddNoteResult, NotesError> = lock.mutex.withLock {
        val text = params.text.trim()
        repository.notes().flatMap { notes ->
            if (notes.any {
                    it.text.trim().equals(
                        text,
                        ignoreCase = true,
                    )
                }
            ) {
                Output.Success(AddNoteResult.Duplicate(text))
            } else {
                repository.add(params.text).map { AddNoteResult.Added(it) }
            }
        }
    }
}

data class AddNoteParams(
    val text: String,
)

sealed interface AddNoteResult {
    data class Added(
        val note: Note,
    ) : AddNoteResult

    data class Duplicate(
        val text: String,
    ) : AddNoteResult
}
