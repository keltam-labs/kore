package com.keltam.kore.fixtures.notes

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreModule
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState

/** El punto de entrada de la feature: Kore genera `NotesKore.koinModule` y `NotesKoreManifest`. */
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

public sealed interface NotesUiEffect : UiEffect

/** El formateador que Koin inyecta en el ViewModel; lo declara la app. */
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
        setUiState { copy(notes = notes + formatter.format(text = intent.text)) }
    }

    @Action(NotesUiIntent.Clear::class)
    public fun clear() {
        setUiState { copy(notes = emptyList()) }
    }
}
