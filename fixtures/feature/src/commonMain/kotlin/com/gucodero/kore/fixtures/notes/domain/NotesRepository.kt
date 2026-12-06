package com.gucodero.kore.fixtures.notes.domain

public interface NotesRepository {
    public suspend fun notes(): String
}
