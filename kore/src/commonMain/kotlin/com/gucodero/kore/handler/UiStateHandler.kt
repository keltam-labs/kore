package com.gucodero.kore.handler

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

private const val UI_STATE_KEY = "ui_state"
private const val INITIALIZED_KEY = "initialized_view_model"

/** Interfaz marcadora para los estados de UI: lo que se renderiza. */
public interface UiState

/**
 * Cómo se maneja el estado de la UI.
 *
 * @param S el estado de la UI.
 */
public interface UiStateHandler<S : UiState> {

    /** Emite el estado actual de la UI. */
    public val uiStateFlow: Flow<S>

    public val isInitialized: Boolean

    /** El estado actual de la UI. */
    public val uiState: S

    public fun setUiState(uiState: S)

    /**
     * Cambia el estado a [update] solo si sigue siendo [expect] (por `equals`), de forma atómica. Si [update] es
     * igual al estado actual, no emite. Es la base de [updateUiState], en el que delega el `setUiState { }` de `KoreViewModel`.
     */
    public fun compareAndSetUiState(expect: S, update: S): Boolean {
        if (uiState != expect) return false
        setUiState(update)
        return true
    }

    /**
     * Actualiza el estado a partir del actual de forma atómica: si otro hilo lo cambió mientras [reducer] corría,
     * vuelve a aplicarlo sobre el nuevo (puede correr más de una vez, así que no debe tener efectos). Si el resultado
     * es igual al estado actual, no emite.
     */
    public fun updateUiState(reducer: S.() -> S) {
        while (true) {
            val current = uiState
            if (compareAndSetUiState(current, current.reducer())) return
        }
    }

    public fun init()
}

/**
 * La implementación por defecto de [UiStateHandler]: restaura el estado de [savedStateHandle] si lo tiene, o lo
 * crea con [defaultUiState].
 */
private class DefaultUiStateHandler<S : UiState>(
    private val savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
) : UiStateHandler<S> {

    private var initialized = savedStateHandle.get<Boolean>(INITIALIZED_KEY) ?: false
    override val isInitialized: Boolean get() = initialized
    private val _state = MutableStateFlow(
        if (savedStateHandle.contains(UI_STATE_KEY)) {
            savedStateHandle[UI_STATE_KEY]!!
        } else {
            savedStateHandle.defaultUiState()
        },
    )
    override val uiStateFlow get() = _state
    override val uiState get() = _state.value

    override fun setUiState(uiState: S) {
        if (uiState == _state.value) return
        _state.tryEmit(uiState)
    }

    override fun compareAndSetUiState(expect: S, update: S): Boolean = _state.compareAndSet(expect, update)

    override fun init() {
        savedStateHandle[INITIALIZED_KEY] = true
        initialized = true
    }
}

/**
 * Crea un [UiStateHandler].
 *
 * @param savedStateHandle donde se guarda el estado.
 * @param defaultUiState el estado inicial, si [savedStateHandle] no tiene uno (puede leer los argumentos de la
 *   navegación).
 */
public fun <S : UiState> uiStateHandler(
    savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
): UiStateHandler<S> = DefaultUiStateHandler(savedStateHandle, defaultUiState)
