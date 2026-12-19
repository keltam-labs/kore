package com.keltam.kore.fixtures.notes.domain

import com.keltam.kore.UseCase

@UseCase
public class ReadNotesUC(
    private val repository: NotesRepository,
) {
    public suspend operator fun invoke(params: ReadNotesParams): ReadNotesResult =
        ReadNotesResult(text = params.prefix + repository.notes())
}

public data class ReadNotesParams(
    val prefix: String,
)

public data class ReadNotesResult(
    val text: String,
)
