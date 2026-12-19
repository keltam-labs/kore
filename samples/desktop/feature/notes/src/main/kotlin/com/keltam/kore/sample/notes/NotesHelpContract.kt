package com.keltam.kore.sample.notes

import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import kotlinx.serialization.Serializable

@Serializable
internal data object NotesHelpUiState : UiState

@Serializable
internal sealed interface NotesHelpUiIntent : UiIntent {
    @Serializable
    data object Back : NotesHelpUiIntent
}
