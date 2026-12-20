@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase example params result
@UseCase
class AddNoteUC {
    data class Params(
        val text: String,
    )

    data class Result(
        val text: String?,
    )

    operator fun invoke(params: Params): Result = Result(
        text = params.text.trim().takeIf { it.isNotEmpty() },
    )
}
