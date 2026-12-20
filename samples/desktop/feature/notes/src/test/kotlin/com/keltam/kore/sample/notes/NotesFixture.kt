package com.keltam.kore.sample.notes

import com.keltam.kore.sample.notes.domain.Note

internal fun buildNote(
    id: Int = 1,
    text: String = "Comprar pan",
): Note = Note(
    id = id,
    text = text,
)

internal fun buildNotes(): List<Note> = listOf(
    buildNote(),
    buildNote(
        id = 2,
        text = "Llamar a Ana",
    ),
)
