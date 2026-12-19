package com.keltam.kore.sample.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.navigation.Navigator
import kotlinx.serialization.Serializable

@KoreModel
internal class NotesHelpViewModel(handle: SavedStateHandle) :
    KoreViewModel<NotesHelpUiState, NotesHelpUiIntent, UiEffect>(handle, { NotesHelpUiState }) {

    @Action(NotesHelpUiIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }
}

@Serializable
internal data object NotesHelpUiState : UiState

@Serializable
internal sealed interface NotesHelpUiIntent : UiIntent {
    @Serializable
    data object Back : NotesHelpUiIntent
}
