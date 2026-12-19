package com.keltam.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.sample.notes.NotesHelpUiIntent as UiIntent
import com.keltam.kore.sample.notes.NotesHelpUiState as UiState

@KoreModel
internal class NotesHelpViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<UiState, UiIntent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { UiState },
) {
    @Action(UiIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }
}
