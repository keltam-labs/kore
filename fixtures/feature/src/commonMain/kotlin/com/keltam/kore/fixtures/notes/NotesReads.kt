package com.keltam.kore.fixtures.notes

import com.keltam.kore.Factory
import com.keltam.kore.Single
import com.keltam.kore.fixtures.notes.domain.NotesRepository

/** Keeps the latest read for the lifetime of the Koin instance. */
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
