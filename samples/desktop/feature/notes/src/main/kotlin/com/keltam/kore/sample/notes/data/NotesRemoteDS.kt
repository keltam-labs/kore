package com.keltam.kore.sample.notes.data

import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Body
import com.keltam.kore.networking.Delete
import com.keltam.kore.networking.DtoMapper
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.networking.Path
import com.keltam.kore.networking.Post
import com.keltam.kore.sample.notes.domain.Note
import kotlinx.serialization.Serializable

/** Reads and writes notes with the default HTTP client. */
@RemoteDS
internal interface NotesRemoteDS {
    @Get(path = "notes")
    suspend fun notes(): NetworkOutput<List<Note>>

    @Post(path = "notes")
    suspend fun add(
        @Body note: NewNoteDto,
    ): NetworkOutput<Note>

    @Delete(path = "notes/{id}")
    suspend fun delete(
        @Path id: Int,
    ): NetworkOutput<Unit>
}

@Serializable
internal data class NoteDto(
    val id: Int,
    val text: String,
)

@Serializable
internal data class NewNoteDto(
    val text: String,
)

@DtoMapper
internal fun NoteDto.toNote(): Note = Note(
    id = id,
    text = text,
)
