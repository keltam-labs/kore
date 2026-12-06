package com.gucodero.kore.fixtures.notes.domain

import com.gucodero.kore.UseCase

@UseCase
public class ReadNotesUC(private val repository: NotesRepository) {
    public suspend operator fun invoke(params: ReadNotesParams): ReadNotesResult =
        ReadNotesResult(params.prefix + repository.notes())
}

public data class ReadNotesParams(val prefix: String)

public data class ReadNotesResult(val text: String)
