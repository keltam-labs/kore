package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.sample.notes.domain.Note
import kotlinx.serialization.json.Json

/** Lee y escribe las notas en el formato del servidor. */
@RemoteDS
class NotesRemoteDS(private val api: NotesApi) {
    suspend fun notes(): List<Note> = Json.decodeFromString(api.notes())

    suspend fun add(text: String): Note = Json.decodeFromString(api.add(text))

    suspend fun delete(id: Int) {
        api.delete(id)
    }
}
