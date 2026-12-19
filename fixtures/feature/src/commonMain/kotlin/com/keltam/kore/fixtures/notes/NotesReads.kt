package com.keltam.kore.fixtures.notes

import com.keltam.kore.Factory
import com.keltam.kore.Single
import com.keltam.kore.fixtures.notes.domain.NotesRepository

/** Guarda la última lectura mientras viva la instancia de Koin. */
@Single
public class NotesReads(
    private val repository: NotesRepository,
) {
    public var lastRead: String? = null
        private set

    public suspend fun refresh() {
        lastRead = repository.notes()
    }
}

public class NotesReader(
    public val reads: NotesReads,
)

@Factory
internal fun notesReader(reads: NotesReads): NotesReader = NotesReader(reads = reads)
