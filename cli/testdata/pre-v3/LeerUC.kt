package com.ejemplo.notas.features.notes.domain.usecase

import com.keltam.kore.UseCase

// kore:test usecase v2
@UseCase
class LeerUC {
    operator fun invoke(): String = "Listo"
}
