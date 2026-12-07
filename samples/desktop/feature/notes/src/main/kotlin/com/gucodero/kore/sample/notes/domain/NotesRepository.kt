package com.gucodero.kore.sample.notes.domain

import kotlinx.serialization.Serializable

@Serializable
data class Note(val id: Int, val text: String)

interface NotesRepository {
    suspend fun notes(): List<Note>
    suspend fun add(text: String): Note
    suspend fun delete(id: Int)
}
