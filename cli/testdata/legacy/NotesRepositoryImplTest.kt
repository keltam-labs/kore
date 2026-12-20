@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.data.repository

import kotlin.test.Test
import kotlin.test.assertEquals

class NotesRepositoryImplTest {
    @Test
    fun `Dado un repositorio vacio cuando se agrega un texto entonces aparece en la lista`() {
        val repository = NotesRepositoryImpl()
        val text = "Comprar pan"

        repository.add(text = text)

        assertEquals(
            expected = listOf(element = text),
            actual = repository.list(),
        )
    }
}
