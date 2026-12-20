package com.ejemplo.notas.features.notes.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase v2 params
@UseCase
class EditarUC {
    data class Params(
        val text: String,
    )

    operator fun invoke(params: Params): String = params.text.trim()
}
