package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.Repository
import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.sample.notes.domain.NotesRepository

@Repository
class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun notes(): List<Note> = remote.notes()

    override suspend fun add(text: String): Note = remote.add(text)

    override suspend fun delete(id: Int) = remote.delete(id)
}
