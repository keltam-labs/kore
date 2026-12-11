package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.Repository
import com.gucodero.kore.networking.NetworkError
import com.gucodero.kore.output.mapFailure
import com.gucodero.kore.sample.notes.domain.NotesRepository
import com.gucodero.kore.sample.notes.domain.error.NotesError
import com.gucodero.kore.sync.Concurrent
import com.gucodero.kore.sync.SharedQueue

/** Las altas y bajas se envían en orden. La pantalla puede consultar mientras se guarda una nota. */
@Repository
internal class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    @Concurrent
    override suspend fun notes() = remote.notes().mapFailure { it.toNotesError() }

    @SharedQueue(NoteWrites::class)
    override suspend fun add(text: String) = remote.add(NewNoteDto(text)).mapFailure { it.toNotesError() }

    @SharedQueue(NoteWrites::class)
    override suspend fun delete(id: Int) = remote.delete(id).mapFailure { it.toNotesError() }
}

private fun NetworkError.toNotesError(): NotesError = when (this) {
    is NetworkError.Connectivity -> NotesError(cause)
    is NetworkError.Serialization -> NotesError(cause)
    is NetworkError.Unexpected -> NotesError(cause)
    is NetworkError.Http -> NotesError()
}

internal object NoteWrites
