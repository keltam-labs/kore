package com.ejemplo.notas.features.notes.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase v2 result
@UseCase
class CargarUC {
    data class Result(
        val text: String,
    )

    operator fun invoke(): Result = Result(text = "Listo")
}
