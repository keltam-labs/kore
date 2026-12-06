package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.sample.notes.domain.Note

/** Lee y escribe las notas en el formato del servidor. */
@RemoteDS
class NotesRemoteDS(private val api: NotesApi) {
    suspend fun notes(): List<Note> = api.notes().lineSequence().filter { it.isNotBlank() }.map { it.toNote() }.toList()

    suspend fun add(text: String): Note = api.add(text).toNote()

    suspend fun delete(id: Int) {
        api.delete(id)
    }

    private fun String.toNote(): Note = Note(id = substringBefore('|').toInt(), text = substringAfter('|'))
}
