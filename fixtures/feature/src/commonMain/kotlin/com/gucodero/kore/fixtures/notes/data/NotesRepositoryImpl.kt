package com.gucodero.kore.fixtures.notes.data

import com.gucodero.kore.Repository
import com.gucodero.kore.fixtures.notes.NotesRemoteDS
import com.gucodero.kore.fixtures.notes.domain.NotesRepository
import com.gucodero.kore.output.getOrNull
import com.gucodero.kore.sync.Concurrent

@Repository
public class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun notes(): String = requireNotNull(remote.notes().getOrNull()).text

    @Concurrent
    override suspend fun cachedNotes(): String = "Notas"
}
