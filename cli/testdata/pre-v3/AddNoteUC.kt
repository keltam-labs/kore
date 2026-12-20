@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.domain.usecase

import com.keltam.kore.UseCase
import com.mi_empresa.app.features.notes.domain.repository.NotesRepository

// kore:test usecase v2 example params result
@UseCase
class AddNoteUC(
    private val repository: NotesRepository,
) {
    data class Params(
        val text: String,
    )

    data class Result(
        val text: String?,
    )

    suspend operator fun invoke(params: Params): Result {
        val text = params.text.trim().takeIf { it.isNotEmpty() }
        if (text != null) {
            repository.add(text = text)
        }
        return Result(text = text)
    }
}
