package com.keltam.kore.handler

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Cómo se maneja el estado de la UI.
 *
 * Leer el estado ([uiState], [uiStateFlow]) se puede desde cualquier hilo. El cambio del estado en sí es atómico
 * ([compareAndSetUiState]), pero en un `KoreViewModel` el estado se cambia en `main`: es su regla de hilos, porque
 * con cada cambio pone al día los substates derivados, que no son atómicos. [markInitialized] también se llama en
 * `main`.
 *
 * El estado lo cambian las acciones del ViewModel. [setUiState], [compareAndSetUiState] y [updateUiState] son públicos
 * para que un test o una preview puedan preparar el estado que necesitan; la pantalla no los llama: lee el estado y
 * manda intents.
 *
 * @param S el estado de la UI.
 */
public interface UiStateHandler<S : UiState> {
    /**
     * Emite el estado actual de la UI. Es de solo lectura y siempre tiene valor ([uiState]): se cambia con
     * [setUiState], [compareAndSetUiState] o [updateUiState].
     */
    public val uiStateFlow: StateFlow<S>

    /**
     * Si ya se llamó a [markInitialized] en este handler: sirve para que la inicialización de la pantalla (la carga
     * inicial) corra una sola vez por ViewModel, aunque la pantalla se componga más de una vez.
     *
     * Vive en memoria, con el estado: un ViewModel nuevo empieza sin inicializar y con el estado inicial, aunque
     * reciba el mismo `SavedStateHandle` (por ejemplo, tras la muerte del proceso en Android), así que la carga
     * inicial vuelve a correr.
     *
     * Lo leen kore-compose (al componer la pantalla) y los tests.
     */
    @KoreInternalApi
    public val isInitialized: Boolean

    /** El estado actual de la UI. */
    public val uiState: S

    /**
     * Cambia el estado a [uiState]; si es igual al actual, no emite. Lo llama la app desde sus acciones (en un
     * `KoreViewModel`, también con `setUiState { }`).
     */
    public fun setUiState(uiState: S)

    /**
     * Cambia el estado a [update] solo si sigue siendo [expect] (por `equals`) y devuelve si lo era. La implementación
     * debe hacerlo de forma atómica, comparando y cambiando en un solo paso: [updateUiState] depende de eso para no
     * perder un cambio hecho desde otro hilo. Si [update] es igual al estado actual, no emite. Es la base de
     * [updateUiState], en el que delega el `setUiState { }` de `KoreViewModel`.
     */
    public fun compareAndSetUiState(
        expect: S,
        update: S,
    ): Boolean

    /**
     * Actualiza el estado a partir del actual de forma atómica, con [compareAndSetUiState]: si otro hilo lo cambió
     * mientras [reducer] corría, vuelve a aplicarlo sobre el nuevo (puede correr más de una vez, así que no debe tener
     * efectos). Si el resultado es igual al estado actual, no emite.
     */
    public fun updateUiState(reducer: S.() -> S) {
        updateAtomically(reducer = reducer)
    }

    /**
     * Marca el handler como inicializado: desde aquí [isInitialized] es `true` para siempre. No toca el estado ni
     * lanza nada; solo deja la marca. La llama kore-compose desde `main`, cuando corre la inicialización de la
     * pantalla por primera vez, para no repetirla al volver a componer; la llaman también los tests. No tiene
     * relación con `initialize` de [UiIntentHandler], que arranca el lector de intents.
     */
    @KoreInternalApi
    public fun markInitialized()
}

/**
 * La implementación por defecto de [UiStateHandler]: crea el estado con [defaultUiState] y lo guarda en memoria. No
 * escribe nada en [savedStateHandle]: solo lo pasa a [defaultUiState] para que lea los argumentos de la navegación.
 */
private class DefaultUiStateHandler<S : UiState>(
    savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
) : UiStateHandler<S> {
    /**
     * No se sincroniza: [markInitialized] e [isInitialized] se llaman desde `main` (kore-compose, al componer la
     * pantalla).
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
 * Crea un [UiStateHandler]. El estado vive en memoria: no se guarda en [savedStateHandle] ni se restaura de él.
 *
 * @param savedStateHandle el que recibe el ViewModel; se lo pasa a [defaultUiState].
 * @param defaultUiState el estado inicial; puede leer de [savedStateHandle] los argumentos de la navegación.
 */
public fun <S : UiState> uiStateHandler(
    savedStateHandle: SavedStateHandle,
    defaultUiState: SavedStateHandle.() -> S,
): UiStateHandler<S> = DefaultUiStateHandler(
    savedStateHandle = savedStateHandle,
    defaultUiState = defaultUiState,
)

/** Reintenta sobre el receptor para respetar su implementación de [UiStateHandler.compareAndSetUiState]. */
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
