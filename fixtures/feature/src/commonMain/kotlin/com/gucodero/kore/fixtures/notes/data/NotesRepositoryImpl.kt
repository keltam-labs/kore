package com.gucodero.kore.fixtures.notes.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.fixtures.notes.NotesRemote
import com.gucodero.kore.fixtures.notes.domain.NotesRepository
import com.gucodero.kore.sync.Concurrent

@Repository
public class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun notes(): String = remote.notes()

    @Concurrent
    override suspend fun cachedNotes(): String = "Notas"
}

@RemoteDS
public class NotesRemoteDS(private val api: NotesRemote) {
    public suspend fun notes(): String = api.notes()
}
