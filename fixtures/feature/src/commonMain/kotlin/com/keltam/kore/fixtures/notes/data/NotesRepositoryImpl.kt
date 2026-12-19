package com.keltam.kore.fixtures.notes.data

import com.keltam.kore.Repository
import com.keltam.kore.fixtures.notes.NotesRemoteDS
import com.keltam.kore.fixtures.notes.domain.NotesRepository
import com.keltam.kore.output.getOrNull
import com.keltam.kore.sync.Concurrent

@Repository
public class NotesRepositoryImpl(
    private val remote: NotesRemoteDS,
) : NotesRepository {
    override suspend fun notes(): String = requireNotNull(value = remote.notes().getOrNull()).text

    @Concurrent
    override suspend fun cachedNotes(): String = "Notas"
}
