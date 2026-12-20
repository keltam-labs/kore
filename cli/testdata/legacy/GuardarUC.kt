@file:Suppress("ktlint:standard:package-name")

package com.ejemplo.notas.features.mi_perfil.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase params result
@UseCase
class GuardarUC {
    data class Params(
        val text: String,
    )

    data class Result(
        val text: String,
    )

    operator fun invoke(params: Params): Result = Result(
        text = params.text.trim(),
    )
}
