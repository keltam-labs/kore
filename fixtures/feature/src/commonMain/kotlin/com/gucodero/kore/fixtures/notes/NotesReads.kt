package com.gucodero.kore.fixtures.notes

import com.gucodero.kore.Factory
import com.gucodero.kore.Single
import com.gucodero.kore.fixtures.notes.domain.NotesRepository

/** Guarda la última lectura mientras viva la instancia de Koin. */
@Single
public class NotesReads(private val repository: NotesRepository) {
    public var lastRead: String? = null
        private set

    public suspend fun refresh() {
        lastRead = repository.notes()
    }
}

public class NotesReader(public val reads: NotesReads)

@Factory
internal fun notesReader(reads: NotesReads): NotesReader = NotesReader(reads)
