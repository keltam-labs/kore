package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.gucodero.kore.handler.LoaderHandler
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiEffectHandler
import com.gucodero.kore.handler.UiIntent
import com.gucodero.kore.handler.UiIntentHandler
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.UiStateHandler
import com.gucodero.kore.handler.UiSubstate
import com.gucodero.kore.handler.UiSubstateHandler
import com.gucodero.kore.handler.UncaughtIntentErrors
import com.gucodero.kore.handler.loaderHandler
import com.gucodero.kore.handler.uiEffectHandler
import com.gucodero.kore.handler.uiIntentHandler
import com.gucodero.kore.handler.uiStateHandler
import com.gucodero.kore.handler.uiSubstateHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.reflect.KClass

/**
 * El ViewModel de Kore: estado ([UiState]), intents ([UiIntent]), efectos de un solo disparo ([UiEffect]),
 * substates ([UiSubstate]) y carga global ([LoaderHandler]), cada uno delegado en su handler.
 *
 * Con [KoreModel], Kore genera el despacho de cada intent a su [Action] y lo conecta al crear el ViewModel en Koin
 * ([bindKoreIntents]).
 *
 * ```kotlin
 * @KoreModel
 * class SessionViewModel(
 *     savedStateHandle: SavedStateHandle,
 *     private val sessions: SessionRepository,
 * ) : KoreViewModel<SessionUiState, SessionUiIntent, SessionUiEffect>(
 *     savedStateHandle = savedStateHandle,
 *     defaultUiState = { SessionUiState() },
 * ) {
 *     @Action(SessionUiIntent.Initialization::class)
 *     suspend fun load() { setUiState { copy(sessions = loadingResource()) } }
 * }
 * ```
 *
 * El constructor primario es privado para recibir ya creados el handler del estado, el [viewModelScope] y el
 * [pendingWork]: los handlers delegados se construyen antes que las propiedades, y el de substates necesita el scope
 * para sus temporizadores, el de intents el contador y los substates derivados ([deriveUiSubstate]) el handler del
 * estado. Los ViewModels usan el constructor público.
 *
 * ## Hilos
 *
 * El ViewModel vive en `main`: el `main` del [DispatcherProvider] con el que se construyó, que en la app es el hilo
 * principal y en un test el dispatcher que instala `runKoreTest`. Ahí corren cada intent y lo que se lanza en el
 * [viewModelScope], así que una acción cumple la regla sin hacer nada. Desde cualquier hilo se puede:
 *
 * - enviar intents (`exec()`, [execUiIntent]);
 * - leer y observar: el estado ([uiState], [uiStateFlow]), los substates (`getUiSubstate`, `isUiSubstateEnabled`,
 *   `registerUiSubstate`), la carga ([isLoading], [isLoadingFlow]), los efectos ([setOnUiEffect]) y [pendingWork];
 * - usar `AppSignal` (`send`, `receive`, `onSignal`) y [UncaughtIntentErrors].
 *
 * Todo lo demás va en `main`: construir el ViewModel (con su `init`, donde se declaran los substates derivados),
 * cambiar el estado, habilitar, reemplazar o deshabilitar substates, encender o apagar la carga, enviar efectos,
 * invocar un `singleJobHandler()` y [deriveUiSubstates]. Por eso lo que solo se toca desde `main` no se sincroniza:
 * los temporizadores de los substates, la lista de substates derivados, el trabajo activo de `singleJobHandler()`.
 * El estado en sí cambia de forma atómica, pero los substates derivados se ponen al día después, fuera de esa
 * atomicidad: cambiarlo desde otro hilo puede dejar un substate derivado de un estado viejo. Una acción que salta a
 * otro dispatcher calcula ahí y cambia el estado al volver:
 *
 * ```kotlin
 * val items = withContext(Dispatchers.Default) { parse(raw) }
 * setUiState { copy(items = items) }
 * ```
 */
public abstract class KoreViewModel<S : UiState, I : UiIntent, E : UiEffect> private constructor(
    private val stateHandler: UiStateHandler<S>,
    private val scope: CoroutineScope,
    pendingWork: PendingWork,
    dispatchers: DispatcherProvider,
) : ViewModel(scope),
    PendingWorkOwner,
    UiStateHandler<S> by stateHandler,
    UiIntentHandler<I> by uiIntentHandler(pendingWork, dispatchers),
    UiEffectHandler<E> by uiEffectHandler(),
    LoaderHandler by loaderHandler(),
    UiSubstateHandler by uiSubstateHandler(scope) {

    /**
     * El estado vive en memoria: no se guarda en [savedStateHandle] ni se restaura de él, así que un ViewModel nuevo
     * empieza con [defaultUiState] y sin inicializar ([isInitialized]).
     *
     * @param savedStateHandle el que recibe el ViewModel; se lo pasa a [defaultUiState].
     * @param defaultUiState el estado inicial; puede leer de [savedStateHandle] los argumentos de la navegación.
     */
    public constructor(
        savedStateHandle: SavedStateHandle,
        defaultUiState: SavedStateHandle.() -> S,
    ) : this(savedStateHandle, defaultUiState, KoreDispatchers.provider)

    /** Lee [KoreDispatchers.provider] una sola vez, para que el scope y el handler de intents usen el mismo. */
    private constructor(
        savedStateHandle: SavedStateHandle,
        defaultUiState: SavedStateHandle.() -> S,
        dispatchers: DispatcherProvider,
    ) : this(
        uiStateHandler(savedStateHandle, defaultUiState),
        newViewModelScope(dispatchers),
        PendingWork(),
        dispatchers,
    )

    /**
     * Los substates derivados del estado ([deriveUiSubstate]): cada uno se vuelve a evaluar con cada cambio del
     * estado. Se declaran al construir el ViewModel y después solo se leen. No se sincroniza: se declara y se recorre
     * desde `main` (la regla de hilos de la clase).
     */
    private val derivedUiSubstates = mutableListOf<(S) -> Unit>()

    /**
     * Los intents en curso: cada uno desde que se envía hasta que termina, con lo que lanzó dentro. Solo cuenta; lo
     * esperan los tests.
     */
    final override val pendingWork: PendingWork = pendingWork

    /**
     * El scope del ViewModel. Es también el `viewModelScope` de androidx (se lo pasa a `ViewModel(scope)`), así que
     * la extensión `androidx.lifecycle.viewModelScope` devuelve fuera de la clase un scope con este mismo contexto: el
     * mismo `Job` y el mismo dispatcher.
     *
     * Corre en el `main` del [DispatcherProvider] con el que se construyó el ViewModel ([KoreDispatchers.provider]),
     * no en `Dispatchers.Main`: lo que se lanza en él (los substates temporizados, `singleJobHandler()`) corre en el
     * dispatcher que instala un test. Además agrega un `CoroutineExceptionHandler`: una excepción que nadie atrapa
     * llega a [UncaughtIntentErrors] en vez de escapar sin que nadie la muestre.
     */
    protected val viewModelScope: CoroutineScope = scope

    override fun onCleared() {
        viewModelScope.cancel()
        super.onCleared()
    }

    init {
        @OptIn(KoreInternalApi::class)
        initialize(viewModelScope, ::handleIntent)
    }

    /**
     * El `when` que genera Kore para el [KoreModel]. Es un `CompletableDeferred` y no una variable porque el módulo
     * de Koin lo conecta justo después del constructor: un intent que llegue antes (desde un `init`, por ejemplo)
     * espera a que esté conectado en vez de perderse.
     */
    private val koreIntentDispatcher = CompletableDeferred<suspend (I) -> Unit>()

    /**
     * Conecta el despacho de intents. Lo llama el módulo de Koin que genera Kore al crear un [KoreModel], antes de
     * que la pantalla mande el primer intent. Un test que construye el ViewModel a mano lo llama con el despacho
     * generado (`dispatch<ViewModel>Intent`). Solo se conecta una vez. Por eso pide `@OptIn(KoreInternalApi::class)`:
     * la pantalla no lo llama.
     */
    @KoreInternalApi
    public fun bindKoreIntents(dispatcher: suspend (I) -> Unit) {
        check(!koreIntentDispatcher.isCompleted) { "Kore ya conectó los intents de ${this::class.simpleName}" }
        koreIntentDispatcher.complete(dispatcher)
    }

    /** Atiende un intent con el despacho conectado; si todavía no se conectó, espera a que se conecte. */
    private suspend fun handleIntent(intent: I) {
        koreIntentDispatcher.await()(intent)
    }

    /**
     * Habilita este substate. Sin [timeMillis], si ya está habilitado conserva su valor. Con [timeMillis], toma este
     * valor aunque ya esté habilitado, el reloj vuelve a empezar y se deshabilita solo al pasar ese tiempo (ver
     * [UiSubstateHandler.enableUiSubstate]).
     */
    public inline fun <reified T : UiSubstate> T.enable(timeMillis: Long? = null) {
        if (timeMillis == null) {
            enableUiSubstate(T::class, this)
        } else {
            enableUiSubstate(T::class, this, timeMillis = timeMillis)
        }
    }

    /**
     * Habilita este substate o, si ya está habilitado, lo reemplaza por este valor sin cerrarlo: para una hoja que
     * muestra un estado que cambia mientras está abierta ([enable] conserva el primer valor).
     */
    public inline fun <reified T : UiSubstate> T.enableOrReplace() {
        replaceUiSubstate(T::class, this)
    }

    /** Deshabilita el substate de este tipo. */
    public inline fun <reified T : UiSubstate> T.disable() {
        disableUiSubstate(T::class)
    }

    /**
     * Deriva el substate [kClass] del estado: [derive] dice con qué valor queda habilitado en cada estado, o `null`
     * si queda deshabilitado. Se evalúa al declararlo y con cada cambio del estado, y habilita o reemplaza el valor
     * sin cerrarlo, así que una hoja abierta sigue abierta y se dibuja con lo nuevo. Es para un substate que solo
     * refleja el estado: nadie lo habilita a mano, y quien lo cierra cambia el estado que lo deriva.
     *
     * Se declara en el `init` del ViewModel. Si [derive] lee algo fuera del estado (otro substate), quien lo cambia
     * llama a [deriveUiSubstates].
     */
    protected fun <T : UiSubstate> deriveUiSubstate(kClass: KClass<T>, derive: (S) -> T?) {
        val apply: (S) -> Unit = { state ->
            val value = derive(state)
            if (value == null) disableUiSubstate(kClass) else replaceUiSubstate(kClass, value)
        }
        derivedUiSubstates += apply
        apply(uiState)
    }

    /** Vuelve a evaluar los substates derivados del estado ([deriveUiSubstate]) con el estado actual. */
    protected fun deriveUiSubstates() {
        if (derivedUiSubstates.isEmpty()) return
        val state = uiState
        derivedUiSubstates.forEach { apply -> apply(state) }
    }

    /**
     * Cambia el estado a [uiState] pasando por [compareAndSetUiState], así que, como ahí, los substates derivados se
     * ponen al día solo si el estado cambió. El del handler lo cambiaría sin los substates derivados.
     */
    override fun setUiState(uiState: S) {
        updateUiState { uiState }
    }

    /**
     * Como el del handler; si el estado cambió (si [update] no es igual a [expect]), los substates derivados se ponen
     * al día ([deriveUiSubstate]). Los demás cambios de estado ([setUiState], [updateUiState] y `setUiState { }`)
     * pasan por aquí, así que todos derivan con la misma regla. Se llama desde `main`: el `compareAndSet` del handler
     * es atómico, pero la derivación que sigue no.
     */
    override fun compareAndSetUiState(expect: S, update: S): Boolean {
        if (!stateHandler.compareAndSetUiState(expect, update)) return false
        if (update != expect) deriveUiSubstates()
        return true
    }

    /** El del handler pasaría por su propio [compareAndSetUiState], sin los substates derivados. */
    override fun updateUiState(reducer: S.() -> S) {
        while (true) {
            val current = uiState
            if (compareAndSetUiState(current, current.reducer())) return
        }
    }

    /**
     * Actualiza el estado a partir del actual, de forma atómica: delega en [UiStateHandler.updateUiState], así que si
     * el estado cambia mientras [reduce] corre, lo vuelve a aplicar sobre el nuevo. [reduce] puede correr más de una
     * vez: debe ser puro y no puede suspender. Lo que haya que esperar (una petición, una lectura) se calcula antes y
     * se reduce dentro:
     *
     * ```kotlin
     * val items = repository.load()
     * setUiState { copy(items = items) }
     * ```
     */
    public fun <T : UiState> UiStateHandler<T>.setUiState(reduce: T.() -> T): Unit = updateUiState(reduce)
}

/** El scope del ViewModel, en el `main` de [dispatchers]. */
private fun newViewModelScope(dispatchers: DispatcherProvider): CoroutineScope = CoroutineScope(
    SupervisorJob() + dispatchers.main + CoroutineExceptionHandler { _, error ->
        UncaughtIntentErrors.report(error)
    },
)
