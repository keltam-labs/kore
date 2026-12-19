package com.keltam.kore.sample.notes.domain

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.domain.error.NotesError
import kotlinx.serialization.Serializable

@Serializable
data class Note(
    val id: Int,
    val text: String,
)

interface NotesRepository {
    suspend fun notes(): Output<List<Note>, NotesError>

    suspend fun add(text: String): Output<Note, NotesError>

    suspend fun delete(id: Int): Output<Unit, NotesError>
}
