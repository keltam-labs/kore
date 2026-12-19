package com.keltam.kore.fixtures.app

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.Kore
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.fixtures.notes.NoteFormatter
import com.keltam.kore.fixtures.notes.NotesKore
import org.koin.dsl.module

/** El punto de entrada de la app: Kore genera `AppKore.koinModules`, con el suyo y el de [NotesKore]. */
@Kore(modules = [NotesKore::class])
internal class AppKore

/** Lo que la app declara a mano y piden los ViewModels: el formateador de notas. */
internal val appModule = module {
    single<NoteFormatter> { NoteFormatter { it.trim().uppercase() } }
}

internal data class HomeUiState(
    val visits: Int = 0,
) : UiState

internal sealed interface HomeUiIntent : UiIntent {
    data object Visit : HomeUiIntent
}

internal sealed interface HomeUiEffect : UiEffect

@KoreModel
internal class HomeViewModel(
    savedStateHandle: SavedStateHandle,
) : KoreViewModel<HomeUiState, HomeUiIntent, HomeUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { HomeUiState() },
) {
    @Action(HomeUiIntent.Visit::class)
    fun visit() {
        setUiState { copy(visits = visits + 1) }
    }
}
