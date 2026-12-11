package com.gucodero.kore.fixtures.notes

import com.gucodero.kore.networking.DtoMapper
import kotlinx.serialization.Serializable

@Serializable
internal data class NoteDto(val text: String)

@DtoMapper
internal fun NoteDto.toNote(): Note = Note(text)
