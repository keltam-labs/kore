package com.keltam.kore.fixtures.notes

import com.keltam.kore.networking.DtoMapper
import kotlinx.serialization.Serializable

@Serializable
internal data class NoteDto(
    val text: String,
)

@DtoMapper
internal fun NoteDto.toNote(): Note = Note(text = text)
