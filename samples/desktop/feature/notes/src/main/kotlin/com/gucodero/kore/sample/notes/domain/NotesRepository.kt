package com.gucodero.kore.sample.notes.domain

data class Note(val id: Int, val text: String)

interface NotesRepository {
    suspend fun notes(): List<Note>
    suspend fun add(text: String): Note
    suspend fun delete(id: Int)
}
