package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.networking.Body
import com.gucodero.kore.networking.Delete
import com.gucodero.kore.networking.DtoMapper
import com.gucodero.kore.networking.Get
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.networking.Path
import com.gucodero.kore.networking.Post
import com.gucodero.kore.sample.notes.domain.Note
import kotlinx.serialization.Serializable

/** Lee y escribe notas con el cliente HTTP por defecto. */
@RemoteDS
internal interface NotesRemoteDS {
    @Get("notes")
    suspend fun notes(): NetworkOutput<List<Note>>

    @Post("notes")
    suspend fun add(@Body note: NewNoteDto): NetworkOutput<Note>

    @Delete("notes/{id}")
    suspend fun delete(@Path id: Int): NetworkOutput<Unit>
}

@Serializable
internal data class NoteDto(val id: Int, val text: String)

@Serializable
internal data class NewNoteDto(val text: String)

@DtoMapper
internal fun NoteDto.toNote(): Note = Note(id, text)
