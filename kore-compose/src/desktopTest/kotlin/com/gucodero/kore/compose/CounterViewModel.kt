package com.gucodero.kore.compose

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate

/** El ViewModel de los tests: conecta el despacho a mano, como lo haría el módulo de Koin generado. */
internal class CounterViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()) :
    KoreViewModel<CounterUiState, CounterUiIntent, CounterUiEffect>(
        savedStateHandle = savedStateHandle,
        defaultUiState = { CounterUiState(title = get<String>("title")) },
    ) {

    var loads = 0
        private set

    init {
        bindKoreIntents { intent ->
            when (intent) {
                CounterUiIntent.Load -> loads++
                CounterUiIntent.Increment -> setUiState { copy(count = count + 1) }
                CounterUiIntent.Notify -> CounterUiEffect.Notified(uiState.count).send()
            }
        }
    }
}

internal data class CounterUiState(val count: Int = 0, val title: String? = null) : UiState

internal sealed interface CounterUiIntent : UiIntent {
    data object Load : CounterUiIntent
    data object Increment : CounterUiIntent
    data object Notify : CounterUiIntent
}

internal sealed interface CounterUiEffect : UiEffect {
    data class Notified(val count: Int) : CounterUiEffect
}

internal data class Confirm(val text: String) : UiSubstate

internal data class Toast(val text: String) : UiSubstate
