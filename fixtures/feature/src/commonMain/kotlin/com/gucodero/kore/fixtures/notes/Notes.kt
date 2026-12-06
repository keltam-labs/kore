package com.gucodero.kore.fixtures.notes

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreModule
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState

/** El punto de entrada de la feature: Kore genera `NotesKore.koinModule` y `NotesKoreManifest`. */
@KoreModule
public class NotesKore

public data class NotesUiState(val notes: List<String> = emptyList()) : UiState

public sealed interface NotesUiIntent : UiIntent {
    public data class Add(val text: String) : NotesUiIntent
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
) : KoreViewModel<NotesUiState, NotesUiIntent, NotesUiEffect>(savedStateHandle, { NotesUiState() }) {

    @Action(NotesUiIntent.Add::class)
    public suspend fun add(intent: NotesUiIntent.Add) {
        setUiState { copy(notes = notes + formatter.format(intent.text)) }
    }

    @Action(NotesUiIntent.Clear::class)
    public fun clear() {
        setUiState { copy(notes = emptyList()) }
    }
}
