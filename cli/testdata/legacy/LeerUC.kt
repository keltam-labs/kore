package com.ejemplo.notas.features.notes.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase
@UseCase
class LeerUC {
    operator fun invoke(): String = "Listo"
}
