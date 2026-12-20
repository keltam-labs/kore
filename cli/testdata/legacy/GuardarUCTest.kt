@file:Suppress("ktlint:standard:package-name")

package com.ejemplo.notas.features.mi_perfil.domain.usecase

import kotlin.test.Test
import kotlin.test.assertEquals

class GuardarUCTest {
    @Test
    fun `Dado un caso de uso cuando se ejecuta entonces devuelve el texto`() {
        val useCase = GuardarUC()
        val params = GuardarUC.Params(text = " Listo ")
        val result = useCase(params = params)

        assertEquals(
            expected = GuardarUC.Result(text = "Listo"),
            actual = result,
        )
    }
}
