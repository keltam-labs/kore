@file:Suppress("ktlint:standard:package-name")

package com.mi_empresa.app.features.notes.ui.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.mi_empresa.app.features.notes.domain.repository.NotesRepository
import com.mi_empresa.app.features.notes.domain.usecase.AddNoteUC
import com.mi_empresa.app.features.notes.ui.notes.NotesUiEffect as UiEffect
import com.mi_empresa.app.features.notes.ui.notes.NotesUiIntent as UiIntent
import com.mi_empresa.app.features.notes.ui.notes.NotesUiState as UiState

// kore:test viewmodel example
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val repository: NotesRepository,
    private val addNote: AddNoteUC,
) : KoreViewModel<UiState, UiIntent, UiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { UiState() },
) {
    @Action(UiIntent.Load::class)
    fun load() {
        val notes = repository.list()
        setUiState {
            copy(notes = notes)
        }
    }

    @Action(UiIntent.Edit::class)
    fun edit(intent: UiIntent.Edit) {
        setUiState {
            copy(draft = intent.text)
        }
    }

    @Action(UiIntent.Add::class)
    fun add() {
        val text = addNote(params = AddNoteUC.Params(text = uiState.draft)).text ?: return
        repository.add(text = text)
        val notes = repository.list()
        setUiState {
            copy(
                notes = notes,
                draft = "",
            )
        }
    }
}
