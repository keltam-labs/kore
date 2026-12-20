package com.keltam.kore.handler

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages UI state. Any thread can read [uiState] and [uiStateFlow]. Although [compareAndSetUiState] is atomic,
 * `KoreViewModel` requires changes and [markInitialized] on `main` because derived substate updates are separate.
 *
 * View model actions change state. Public [setUiState], [compareAndSetUiState] and [updateUiState] also let tests
 * and previews prepare state. Screens read state and send intents.
 *
 * @param S UI state type.
 */
public interface UiStateHandler<S : UiState> {
    /**
     * Read-only flow that always holds the current [uiState]. Change it through [setUiState], [compareAndSetUiState]
     * or [updateUiState].
     */
    public val uiStateFlow: StateFlow<S>

    /**
     * Whether [markInitialized] has run. Allows initial loading once per view model across compositions. Like state,
     * this flag lives in memory. A new view model starts uninitialized with initial state even with the same
     * `SavedStateHandle`, so loading runs again after Android process death. Read by kore-compose during composition
     * and by tests.
     */
    @KoreInternalApi
    public val isInitialized: Boolean

    /** Current UI state. */
    public val uiState: S

    /**
     * Sets [uiState] without emitting equal values. Called by app actions, also through `setUiState { }` on
     * `KoreViewModel`.
     */
    public fun setUiState(uiState: S)

    /**
     * Sets [update] only if current state equals [expect] by `equals` and returns whether it matched. Implement
     * comparison and replacement atomically so [updateUiState] cannot lose concurrent updates. Equal values cause no
     * emission. `KoreViewModel` delegates `setUiState { }` to [updateUiState].
     */
    public fun compareAndSetUiState(
        expect: S,
        update: S,
    ): Boolean

    /**
     * Atomically updates state with [compareAndSetUiState]. Concurrent changes retry [reducer] on the new state, so
     * keep it free of side effects. Equal results cause no emission.
     */
    public fun updateUiState(reducer: S.() -> S) {
        updateAtomically(reducer = reducer)
    }

    /**
     * Permanently sets [isInitialized] to `true` without changing state or launching work. Called by kore-compose on
     * `main` during initial screen setup to avoid repeating it on recomposition, and by tests. The separate
     * `initialize` method on [UiIntentHandler] starts the intent reader.
     */
    @KoreInternalApi
    public fun markInitialized()
}

/**
 * Default [UiStateHandler]. Keeps state from [defaultUiState] in memory and only forwards [savedStateHandle] for
 * reading route arguments without writing to it.
 */
private class DefaultUiStateHandler<S : UiState>(
    savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
) : UiStateHandler<S> {
    /**
     * No synchronization needed. During composition kore-compose calls [markInitialized] and [isInitialized] on
     * `main`.
     */
    private var initialized = false

    @KoreInternalApi
    override val isInitialized: Boolean get() = initialized
    private val mutableState = MutableStateFlow(value = savedStateHandle.defaultUiState())
    override val uiStateFlow: StateFlow<S> = mutableState.asStateFlow()
    override val uiState get() = mutableState.value

    override fun setUiState(uiState: S) {
        if (uiState == mutableState.value) {
            return
        }
        mutableState.tryEmit(value = uiState)
    }

    override fun compareAndSetUiState(
        expect: S,
        update: S,
    ): Boolean = mutableState.compareAndSet(
        expect = expect,
        update = update,
    )

    @KoreInternalApi
    override fun markInitialized() {
        initialized = true
    }
}

/**
 * Creates a [UiStateHandler] with in-memory state. State is neither saved to nor restored from [savedStateHandle].
 *
 * @param savedStateHandle View model handle forwarded to [defaultUiState].
 * @param defaultUiState Initial state factory that can read route arguments from [savedStateHandle].
 */
public fun <S : UiState> uiStateHandler(
    savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
): UiStateHandler<S> = DefaultUiStateHandler(
    savedStateHandle = savedStateHandle,
    defaultUiState = defaultUiState,
)

/** Retry on the receiver to respect its [UiStateHandler.compareAndSetUiState] implementation. */
internal fun <S : UiState> UiStateHandler<S>.updateAtomically(reducer: S.() -> S) {
    while (true) {
        val current = uiState
        if (compareAndSetUiState(
                expect = current,
                update = current.reducer(),
            )
        ) {
            return
        }
    }
}
