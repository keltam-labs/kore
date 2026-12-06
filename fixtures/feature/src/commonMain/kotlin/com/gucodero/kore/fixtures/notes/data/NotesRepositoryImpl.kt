package com.gucodero.kore.fixtures.notes.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.Repository
import com.gucodero.kore.fixtures.notes.NotesRemote
import com.gucodero.kore.fixtures.notes.domain.NotesRepository

@Repository
public class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun notes(): String = remote.notes()
}

@RemoteDS
public class NotesRemoteDS(private val api: NotesRemote) {
    public suspend fun notes(): String = api.notes()
}
