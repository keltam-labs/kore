package com.keltam.kore.fixtures.notes.domain

public interface NotesRepository {
    public suspend fun notes(): String

    public suspend fun cachedNotes(): String
}
