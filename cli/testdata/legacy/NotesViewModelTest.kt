@file:Suppress("ktlint:standard:package-name")
@file:OptIn(KoreInternalApi::class)

package com.mi_empresa.app.features.notes.ui.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import com.mi_empresa.app.features.notes.domain.usecase.AddNoteUC
import com.mi_empresa.app.features.notes.fixture.FakeNotesRepository
import kotlin.test.Test
import kotlin.test.assertEquals

class NotesViewModelTest {
    @Test
    fun `Dado un borrador cuando se agrega entonces aparece la nota`() = runKoreTest {
        val repository = FakeNotesRepository()
        val vm = NotesViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = repository,
            addNote = AddNoteUC(),
        )
        vm.bindKoreIntents {
            dispatchNotesViewModelIntent(
                viewModel = vm,
                intent = it,
            )
        }
        vm.execUiIntent(intent = NotesUiIntent.Edit(text = "Comprar pan"))
        awaitIdle(owner = vm)

        vm.execUiIntent(intent = NotesUiIntent.Add)
        awaitIdle(owner = vm)

        assertEquals(
            expected = listOf(element = "Comprar pan"),
            actual = vm.uiState.notes,
        )
        assertEquals(
            expected = "",
            actual = vm.uiState.draft,
        )
    }
}
