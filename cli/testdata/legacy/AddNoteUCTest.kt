@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.domain.usecase

import kotlin.test.Test
import kotlin.test.assertEquals

class AddNoteUCTest {
    @Test
    fun `Dado un texto con espacios cuando se prepara entonces se devuelve limpio`() {
        val useCase = AddNoteUC()
        val params = AddNoteUC.Params(text = " Comprar pan ")

        val result = useCase(params = params)

        assertEquals(
            expected = AddNoteUC.Result(text = "Comprar pan"),
            actual = result,
        )
    }
}
