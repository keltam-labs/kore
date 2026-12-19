package com.keltam.kore.sample.notes.data

import com.keltam.kore.Repository
import com.keltam.kore.networking.NetworkError
import com.keltam.kore.output.mapFailure
import com.keltam.kore.sample.notes.domain.NotesRepository
import com.keltam.kore.sample.notes.domain.error.NotesError
import com.keltam.kore.sync.Concurrent
import com.keltam.kore.sync.SharedQueue

/** Las altas y bajas se envían en orden. La pantalla puede consultar mientras se guarda una nota. */
@Repository
internal class NotesRepositoryImpl(
    private val remote: NotesRemoteDS,
) : NotesRepository {
    @Concurrent
    override suspend fun notes() = remote.notes().mapFailure { it.toNotesError() }

    @SharedQueue(marker = NoteWrites::class)
    override suspend fun add(text: String) = remote.add(note = NewNoteDto(text = text)).mapFailure { it.toNotesError() }

    @SharedQueue(marker = NoteWrites::class)
    override suspend fun delete(id: Int) = remote.delete(id = id).mapFailure { it.toNotesError() }
}

private fun NetworkError.toNotesError(): NotesError = when (this) {
    is NetworkError.Connectivity -> NotesError(cause = cause)
    is NetworkError.Serialization -> NotesError(cause = cause)
    is NetworkError.Unexpected -> NotesError(cause = cause)
    is NetworkError.Http -> NotesError()
}

internal object NoteWrites
