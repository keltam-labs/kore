package com.ejemplo.notas.features.notes.domain.usecase

import kotlin.test.Test
import kotlin.test.assertEquals

class LeerUCTest {
    @Test
    fun `Dado un caso de uso cuando se ejecuta entonces devuelve el texto`() {
        val useCase = LeerUC()
        val result = useCase()

        assertEquals(
            expected = "Listo",
            actual = result,
        )
    }
}
