package com.keltam.kore.fixtures.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreModule
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import kotlinx.serialization.Serializable

/** Feature entry point. Kore generates `NotesKore.koinModule` and `NotesKoreManifest`. */
@KoreModule
public class NotesKore

public data class NotesUiState(
    val notes: List<String> = emptyList(),
) : UiState

public sealed interface NotesUiIntent : UiIntent {
    public data class Add(
        val text: String,
    ) : NotesUiIntent

    public data object Clear : NotesUiIntent
}

@Serializable
public sealed interface NotesUiEffect : UiEffect {
    @Serializable
    public data class Added(
        val text: String,
    ) : NotesUiEffect

    @Serializable
    public data object Cleared : NotesUiEffect
}

/** The app declares the formatter that Koin injects into the ViewModel. */
public fun interface NoteFormatter {
    public fun format(text: String): String
}

@KoreModel
public class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val formatter: NoteFormatter,
) : KoreViewModel<NotesUiState, NotesUiIntent, NotesUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { NotesUiState() },
) {
    @Action(NotesUiIntent.Add::class)
    public suspend fun add(intent: NotesUiIntent.Add) {
        val text = formatter.format(text = intent.text)
        setUiState { copy(notes = notes + text) }
        NotesUiEffect.Added(text = text).send()
    }

    @Action(NotesUiIntent.Clear::class)
    public fun clear() {
        setUiState { copy(notes = emptyList()) }
        NotesUiEffect.Cleared.send()
    }
}
