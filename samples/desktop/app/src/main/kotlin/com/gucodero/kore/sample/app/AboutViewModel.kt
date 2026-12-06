package com.gucodero.kore.sample.app

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.AppSignal
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.ResourceState
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate
import com.gucodero.kore.loadingResource
import com.gucodero.kore.noneResource
import com.gucodero.kore.sample.notes.NOTES_CHANGED
import com.gucodero.kore.successResource
import kotlin.time.Duration.Companion.seconds

/** Un ViewModel de la app (no de una feature): el estado del servidor, y reiniciar las notas. */
@KoreModel
internal class AboutViewModel(
    savedStateHandle: SavedStateHandle,
    private val status: StatusApi,
) : KoreViewModel<AboutUiState, AboutUiIntent, AboutUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { AboutUiState() },
) {
    @Action(AboutUiIntent.Initialization::class)
    suspend fun load() {
        setUiState { copy(status = loadingResource()) }
        val text = status.status()
        setUiState { copy(status = successResource(text)) }
    }

    @Action(AboutUiIntent.ResetNotes::class)
    suspend fun resetNotes() {
        status.reset()
        // La pantalla de notas está viva detrás de esta: la señal le dice que vuelva a cargar.
        AppSignal.send(NOTES_CHANGED)
        // Un aviso que se cierra solo.
        AboutUiSubstate.ResetDone.enable(duration = 2.seconds)
        AboutUiIntent.Initialization.exec()
    }

    @Action(AboutUiIntent.Back::class)
    fun back() {
        AboutUiEffect.Back.send()
    }
}

internal data class AboutUiState(val status: ResourceState<String> = noneResource()) : UiState

internal sealed interface AboutUiIntent : UiIntent {
    data object Initialization : AboutUiIntent
    data object ResetNotes : AboutUiIntent
    data object Back : AboutUiIntent
}

internal sealed interface AboutUiEffect : UiEffect {
    data object Back : AboutUiEffect
}

internal sealed interface AboutUiSubstate : UiSubstate {
    data object ResetDone : AboutUiSubstate
}
