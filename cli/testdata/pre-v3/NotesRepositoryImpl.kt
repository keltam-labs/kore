@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.data.repository

import com.keltam.kore.Repository
import com.keltam.kore.Single
import com.mi_empresa.app.features.notes.domain.repository.NotesRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// kore:test repository v2
@Repository
class NotesRepositoryImpl(
    private val store: NotesStore,
) : NotesRepository {
    override suspend fun list(): List<String> = store.list()

    override suspend fun add(text: String) {
        store.add(text = text)
    }
}

interface NotesStore {
    suspend fun list(): List<String>

    suspend fun add(text: String)
}

@Single(binds = [NotesStore::class])
class NotesStoreImpl : NotesStore {
    private val mutex = Mutex()
    private val items = mutableListOf<String>()

    override suspend fun list(): List<String> = mutex.withLock { items.toList() }

    override suspend fun add(text: String) {
        mutex.withLock { items.add(element = text) }
    }
}
