package com.gucodero.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.gucodero.kore.handler.DefaultIntentHandler
import com.gucodero.kore.handler.LoaderHandler
import com.gucodero.kore.handler.UiEffectHandler
import com.gucodero.kore.handler.UiIntentHandler
import com.gucodero.kore.handler.UiStateHandler
import com.gucodero.kore.handler.UiSubstateHandler
import com.gucodero.kore.handler.loaderHandler
import com.gucodero.kore.handler.uiEffectHandler
import com.gucodero.kore.handler.uiStateHandler
import com.gucodero.kore.handler.uiSubstateHandler
import com.gucodero.kore.navigation.NavCommand
import com.gucodero.kore.navigation.Navigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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
 * El constructor primario es privado para recibir ya creados los handlers del estado y de los substates, el
 * [viewModelScope] y el [pendingWork]: los handlers delegados se construyen antes que las propiedades, y el de
 * substates necesita el scope para sus temporizadores, el de intents el contador y los substates derivados
 * ([deriveUiSubstate]) los handlers del estado y de los substates. Los ViewModels usan el constructor público.
 *
 * ## Hilos
 *
 * El ViewModel vive en `main`: el `main` del [DispatcherProvider] con el que se construyó, que en la app es el hilo
 * principal y en un test el dispatcher que instala `runKoreTest`. Ahí corren cada intent y lo que se lanza en el
 * [viewModelScope], así que una acción cumple la regla sin hacer nada. Desde cualquier hilo se puede:
 *
 * - enviar intents (`exec()`, [execUiIntent], [dispatch]);
 * - leer y observar: el estado ([uiState], [uiStateFlow]), los substates (`getUiSubstate`, `isUiSubstateEnabled`,
 *   `observeUiSubstate`), la carga ([isLoading], [isLoadingFlow]), los efectos ([collectUiEffects]) y [pendingWork];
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
 *
 * ## Quién cambia el estado
 *
 * El estado lo cambian las acciones del ViewModel. [setUiState], [compareAndSetUiState] y [updateUiState] quedan
 * públicos por la delegación en [UiStateHandler], y son parte del contrato: sirven para que un test o una preview
 * preparen el estado que necesitan. La pantalla no los llama: lee el estado y manda intents.
 */
public abstract class KoreViewModel<S : UiState, I : UiIntent, E : UiEffect> private constructor(
    savedStateHandle: SavedStateHandle,
    private val stateHandler: UiStateHandler<S>,
    private val scope: CoroutineScope,
    pendingWork: PendingWork,
    private val intentHandler: DefaultIntentHandler<I>,
    private val substateHandler: UiSubstateHandler = uiSubstateHandler(scope),
    private val effectHandler: UiEffectHandler<E> = uiEffectHandler(),
) : ViewModel(scope),
    PendingWorkOwner,
    UiStateHandler<S> by stateHandler,
    UiIntentHandler<I> by intentHandler,
    UiEffectHandler<E> by effectHandler,
    LoaderHandler by loaderHandler(),
    UiSubstateHandler by substateHandler {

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
        pendingWork: PendingWork = PendingWork(),
    ) : this(
        savedStateHandle,
        uiStateHandler(savedStateHandle, defaultUiState),
        newViewModelScope(dispatchers),
        pendingWork,
        DefaultIntentHandler(pendingWork, dispatchers),
    )

    /** El handle recibido al crear el ViewModel, que puede contener los argumentos de su entrada. */
    @KoreInternalApi
    public val koreSavedStateHandle: SavedStateHandle = savedStateHandle

    /** El destino generado se encarga de consumir las órdenes de esta entrada. */
    @KoreInternalApi
    public var navigationHandledByHost: Boolean = false

    private data class DispatchEmissions(
        val effects: List<UiEffect> = emptyList(),
        val commands: List<NavCommand> = emptyList(),
    )

    private class NavigationCapture(
        val owner: KoreViewModel<*, *, *>,
        val emissions: MutableStateFlow<DispatchEmissions>,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<NavigationCapture>
    }

    // Se instala solo mientras se ejecuta un tramo de la corrutina en main. Otros intents pueden
    // avanzar mientras este está suspendido sin que se mezclen sus emisiones.
    private var dispatchCapture: MutableStateFlow<DispatchEmissions>? = null

    private open inner class CapturingDispatcher(
        private val main: CoroutineDispatcher,
        private val capture: MutableStateFlow<DispatchEmissions>,
    ) : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val wrapped = Runnable { withDispatchCapture(capture) { block.run() } }
            if (main.isDispatchNeeded(context)) main.dispatch(context, wrapped) else wrapped.run()
        }
    }

    private inline fun <T> withDispatchCapture(capture: MutableStateFlow<DispatchEmissions>?, block: () -> T): T {
        val previous = dispatchCapture
        dispatchCapture = capture
        try {
            return block()
        } finally {
            dispatchCapture = previous
        }
    }

    // Delega los temporizadores para conservar el reloj virtual del dispatcher de test.
    @OptIn(InternalCoroutinesApi::class)
    private inner class CapturingDelayDispatcher(
        main: CoroutineDispatcher,
        delay: Delay,
        capture: MutableStateFlow<DispatchEmissions>,
    ) : CapturingDispatcher(main, capture), Delay by delay

    override fun E.send(): Unit = emitEffect(this)

    override fun sendUiEffect(effect: E): Unit = emitEffect(effect)

    private fun emitEffect(effect: E) {
        dispatchCapture?.update { it.copy(effects = it.effects + effect) }
        effectHandler.sendUiEffect(effect)
    }

    private val navigationQueue = Channel<NavCommand>(Channel.UNLIMITED)
    private val navigationReady = Channel<Unit>(Channel.UNLIMITED, onUndeliveredElement = { signalNavigation() })

    private fun signalNavigation() {
        navigationReady.trySend(Unit).getOrThrow()
    }

    /**
     * Cada orden se entrega a un solo colector, en orden de emisión. La recepción suspendida solo toma un aviso:
     * si se cancela, se repone el aviso y la orden sigue en la cabeza de la cola. Con un consumidor síncrono,
     * retirar la orden y aplicarla ocurren sin suspensión.
     */
    public val navigationCommands: Flow<NavCommand> = navigationReady.receiveAsFlow().map {
        val context = currentCoroutineContext()
        if (!context.isActive) {
            signalNavigation()
            context.ensureActive()
        }
        navigationQueue.tryReceive().getOrThrow()
    }

    private var driverStateEncoder: ((S) -> String)? = null

    /** Instala el encoder que KSP genera para el estado serializable. */
    @KoreInternalApi
    public fun bindDriverState(encode: (S) -> String) {
        driverStateEncoder = encode
    }

    /** Codifica un estado de este ViewModel cuando su módulo compiló con el driver. */
    @KoreInternalApi
    @Suppress("UNCHECKED_CAST")
    public fun driverStateJson(state: UiState = uiState): String? = driverStateEncoder?.invoke(state as S)

    /** Crea un navegador para encolar órdenes fuera del despacho generado. */
    @KoreInternalApi
    public fun navigatorForAction(
        viewModel: String,
        action: String,
        navigatesTo: Set<KClass<*>>,
        returnsResult: Set<KClass<*>>,
    ): Navigator = navigatorForAction(viewModel, action, navigatesTo, returnsResult, EmptyCoroutineContext)

    /**
     * Crea el navegador con el contrato de una acción. El despacho generado pasa su [context] para
     * atribuir las órdenes a esta llamada, aunque la acción cambie de dispatcher.
     */
    @KoreInternalApi
    public fun navigatorForAction(
        viewModel: String,
        action: String,
        navigatesTo: Set<KClass<*>>,
        returnsResult: Set<KClass<*>>,
        context: CoroutineContext,
    ): Navigator {
        val actionCapture = context[NavigationCapture]?.takeIf { it.owner === this }?.emissions
        return Navigator(viewModel, action, navigatesTo.toSet(), returnsResult.toSet()) { command ->
            if (actionCapture != null) {
                command.receipt = CompletableDeferred()
                actionCapture.update { it.copy(commands = it.commands + command) }
            }
            navigationQueue.trySend(command).getOrThrow()
            signalNavigation()
        }
    }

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

    private class IntentBinding<I : UiIntent>(
        val dispatcher: suspend (I) -> Unit,
        val decoder: KoreIntentDecoder<I>?,
        val acceptsResult: (Any) -> Boolean,
    )

    /**
     * El módulo de Koin conecta el despacho y el decodificador después del constructor. Los intents que llegan
     * antes esperan a que se conecten.
     */
    private val koreIntentBinding = CompletableDeferred<IntentBinding<I>>()

    /**
     * Si ya se programó el aviso de intents sin conectar ([warnIfNeverBound]). Es un `MutableStateFlow` por su
     * `compareAndSet` atómico: el aviso se programa una sola vez por ViewModel.
     */
    private val unboundWarningScheduled = MutableStateFlow(false)

    // Va después de todas las propiedades: con un dispatcher inmediato, el lector de intents arranca aquí mismo y lee
    // las de arriba.
    init {
        @OptIn(KoreInternalApi::class)
        initialize(viewModelScope, ::handleIntent)
    }

    /**
     * Conecta el despacho de intents. Lo llama el módulo de Koin que genera Kore al crear un [KoreModel], antes de
     * que la pantalla mande el primer intent. Un test que construye el ViewModel a mano lo llama con el despacho
     * generado (`dispatch<ViewModel>Intent`). Solo se conecta una vez. Por eso pide `@OptIn(KoreInternalApi::class)`:
     * la pantalla no lo llama.
     *
     * Si llega un intent y a los 5 segundos nadie lo llamó, Kore lo avisa una vez en [UncaughtIntentErrors] con un
     * [IllegalStateException]; los intents siguen esperando a que se conecte.
     */
    @KoreInternalApi
    public fun bindKoreIntents(dispatcher: suspend (I) -> Unit) {
        bindKoreIntents(null, dispatcher)
    }

    /** Conecta en una sola operación el decodificador y el despacho que genera Kore. */
    @KoreInternalApi
    public fun bindKoreIntents(decoder: KoreIntentDecoder<I>?, dispatcher: suspend (I) -> Unit) {
        bindKoreIntents(decoder, { false }, dispatcher)
    }

    /** Conecta también la comprobación generada para resultados de navegación. */
    @KoreInternalApi
    public fun bindKoreIntents(
        decoder: KoreIntentDecoder<I>?,
        acceptsResult: (Any) -> Boolean,
        dispatcher: suspend (I) -> Unit,
    ) {
        check(koreIntentBinding.complete(IntentBinding(dispatcher, decoder, acceptsResult))) {
            "Kore ya conectó los intents de ${this::class.simpleName}"
        }
    }

    /** Comprueba el contrato generado antes de enviar un resultado por la cola de intents. */
    @KoreInternalApi
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    public fun enqueueKoreResult(result: Any): Boolean {
        if (!koreIntentBinding.isCompleted || !koreIntentBinding.getCompleted().acceptsResult(result)) return false
        @Suppress("UNCHECKED_CAST")
        execUiIntent(result as I)
        return true
    }

    override fun I.exec(): Unit = execUiIntent(this)

    /**
     * Encola [intent] para el despacho de Kore. Es final para que el envío tipado y [dispatch] compartan
     * el mismo handler y un solo turno de cola por intent.
     */
    final override fun execUiIntent(intent: I): Unit = intentHandler.execUiIntent(intent)

    /**
     * Envía un intent serializado por la misma cola que [exec] y [execUiIntent]. Koin conecta el decodificador al
     * crear el ViewModel si la raíz sellada y las hojas concretas llevan `@Serializable` y el módulo incluye
     * `kotlinx-serialization-json`. El plugin de serialización de Kotlin genera el serializer, que se busca al
     * decodificar. El Kore spec publica la disponibilidad del decodificador generado en
     * `dispatchable`, el nombre serial de cada variante concreta en `type` y el tipo que atiende la acción
     * en `action.handles`. Para armar el JSON, usa las claves de `fields`, que respetan `@SerialName`
     * y excluyen las propiedades `@Transient`. El decodificador generado desactiva los alias de `@JsonNames`.
     * Puedes omitir los campos con `required: false`.
     *
     * Si falta el decodificador o el serializer, el tipo es desconocido o el JSON no corresponde,
     * [UncaughtIntentErrors] recibe una [KoreIntentDecodingException].
     *
     * Después de decodificar, en el mismo turno de la cola y antes de llamar a la acción, Kore valida
     * los campos del JSON recibido con las restricciones de `inputSchema`. Los campos omitidos toman
     * los valores por defecto del código, que se consideran confiables y quedan fuera de la validación.
     * Si falla alguna restricción, [UncaughtIntentErrors] recibe una [KoreIntentValidationException]
     * con rutas JSON Pointer. [exec] y [execUiIntent] despachan valores Kotlin directamente.
     *
     * @param type nombre serial del intent concreto.
     * @param json objeto JSON con los campos del intent. Para un objeto sin campos, usa `{}`. En el
     *   decodificador generado, los campos polimórficos usan `["nombreSerial", {…}]`. Kore valida las
     *   variantes de los tipos sellados serializables. Las variantes del polimorfismo abierto quedan
     *   fuera de la validación y KSP avisa si encuentra una subclase con restricciones en el módulo.
     */
    public fun dispatch(type: String, json: String): Unit = intentHandler.enqueue { decodeIntent(type, json) }

    /**
     * Encola un intent por texto y espera su resultado durante [timeout], incluida la espera en la cola.
     * Si vence antes de que la cola empiece a atender el intento, se invalida su turno y se puede reintentar.
     * Si ya empezó, devuelve el estado y las emisiones recogidas junto a [KoreDispatchTimeoutException].
     * En ese caso, evita reintentar: el intento sigue en curso y sus fallos llegan a [UncaughtIntentErrors].
     * [beforeAction] valida el despacho al atender su turno, antes de decodificar el intent.
     * Captura los efectos mientras la acción y su trabajo estructurado corren en el dispatcher de la acción.
     * Un efecto emitido tras saltar explícitamente a otro dispatcher (por ejemplo, `withContext(Dispatchers.Main)`)
     * llega a su consumidor habitual, pero queda fuera del resultado. Al volver, se reanuda la captura.
     * Las órdenes emitidas por el [Navigator] de la acción se atribuyen a ese despacho y se encolan como siempre.
     */
    @KoreInternalApi
    @OptIn(InternalCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    public suspend fun dispatchAwaiting(
        type: String,
        json: String,
        timeout: Duration,
        beforeAction: suspend () -> Unit = {},
    ): KoreDispatchResult = coroutineScope {
        val capture = MutableStateFlow(DispatchEmissions())
        fun snapshot(error: Throwable?): KoreDispatchResult {
            val emissions = capture.value
            return KoreDispatchResult(uiState, emissions.effects, emissions.commands, error)
        }
        if (timeout <= Duration.ZERO) return@coroutineScope snapshot(KoreDispatchTimeoutException(timeout, started = false))
        val result = CompletableDeferred<KoreDispatchResult>(scope.coroutineContext[Job])
        // La cola y el temporizador compiten por el turno. Solo quien lo toma puede iniciar el intento.
        val claimed = MutableStateFlow(false)
        val deadline = if (timeout == Duration.INFINITE) null else launch(start = CoroutineStart.UNDISPATCHED) {
            delay(timeout)
            val started = !claimed.compareAndSet(expect = false, update = true)
            result.complete(snapshot(KoreDispatchTimeoutException(timeout, started)))
        }
        var received = false
        try {
            intentHandler.enqueueWork { handle ->
                if (!claimed.compareAndSet(expect = false, update = true)) return@enqueueWork
                val main = currentCoroutineContext()[ContinuationInterceptor] as CoroutineDispatcher
                val dispatcher = if (main is Delay) CapturingDelayDispatcher(main, main, capture)
                    else CapturingDispatcher(main, capture)
                val actionContext = dispatcher + NavigationCapture(this@KoreViewModel, capture)
                coroutineScope {
                    val action = withDispatchCapture(capture) {
                        async(actionContext, start = CoroutineStart.UNDISPATCHED) {
                            val error = try {
                                coroutineScope { handle(decodeIntent(type, json, beforeAction)) }
                                null
                            } catch (error: Throwable) {
                                currentCoroutineContext().ensureActive()
                                error
                            }
                            snapshot(error)
                        }
                    }
                    val completed = try {
                        action.await()
                    } catch (error: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        snapshot(error)
                    }
                    withDispatchCapture(null) {
                        if (!result.complete(completed)) {
                            completed.error?.takeUnless { it is BeforeActionFailure }?.let { throw it }
                        }
                    }
                }
            }
            val completed = result.await()
            received = true
            val validation = completed.error as? BeforeActionFailure
            if (validation == null) completed else completed.copy(error = validation.failure)
        } finally {
            deadline?.cancel()
            claimed.compareAndSet(expect = false, update = true)
            result.cancel()
            // Si la acción completó el resultado justo antes de cancelar la espera, el llamador lo reporta.
            if (!received && result.isCompleted && !result.isCancelled) {
                result.getCompleted().error
                    ?.takeUnless { it is KoreDispatchTimeoutException || it is BeforeActionFailure }
                    ?.let(UncaughtIntentErrors::report)
            }
        }
    }

    private class BeforeActionFailure(val failure: Throwable) : RuntimeException(failure)

    private suspend fun decodeIntent(type: String, json: String, beforeAction: suspend () -> Unit = {}): I {
        val decoder = awaitIntentBinding().decoder
        try {
            beforeAction()
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            throw BeforeActionFailure(error)
        }
        if (decoder == null) throw KoreIntentDecodingException(type, "El ViewModel no tiene decodificador de intents")
        return try {
            decoder.decode(type, json)
        } catch (error: CancellationException) {
            throw error
        } catch (error: KoreIntentValidationException) {
            throw error
        } catch (error: KoreIntentDecodingException) {
            throw error
        } catch (error: Exception) {
            throw KoreIntentDecodingException(type, "No se pudo decodificar el intent", error)
        }
    }

    private suspend fun handleIntent(intent: I) {
        awaitIntentBinding().dispatcher(intent)
    }

    private suspend fun awaitIntentBinding(): IntentBinding<I> {
        if (!koreIntentBinding.isCompleted) warnIfNeverBound()
        return koreIntentBinding.await()
    }

    /**
     * Avisa en [UncaughtIntentErrors], una sola vez, si el despacho sigue sin conectar después de
     * [UNBOUND_INTENTS_WARNING_DELAY]: sin el aviso, un ViewModel creado fuera del módulo de Koin generado (o un test
     * que no llama a [bindKoreIntents]) deja sus intents esperando para siempre sin rastro. No avisa enseguida porque
     * un intent enviado desde el `init` llega antes de que el módulo conecte el despacho. Espera en el
     * [viewModelScope], así que no cuenta en [pendingWork] y en un test corre con el reloj del test.
     */
    private fun warnIfNeverBound() {
        if (!unboundWarningScheduled.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            val bound = withTimeoutOrNull(UNBOUND_INTENTS_WARNING_DELAY) { koreIntentBinding.await() }
            if (bound == null) {
                UncaughtIntentErrors.report(
                    IllegalStateException(
                        "${this@KoreViewModel::class.simpleName} recibe intents y nadie llamó a bindKoreIntents: " +
                            "esperan sin atenderse hasta que se conecte el despacho",
                    ),
                )
            }
        }
    }

    /**
     * Habilita este substate en el slot de su clase: la del valor, no la del tipo con que se declaró. Un valor
     * declarado con su supertipo sellado (`val hoja: SessionUiSubstate = SessionUiSubstate.ConfirmClose`) cae en el
     * slot de `ConfirmClose`, el que lee la pantalla con `observeUiSubstate`. Para habilitarlo en el slot de un
     * supertipo está [enableUiSubstate] con su `KClass`.
     *
     * Sin [duration], si ya está habilitado conserva su valor. Con [duration], toma este valor aunque ya esté
     * habilitado, el reloj vuelve a empezar y se deshabilita solo al pasar ese tiempo (ver
     * [UiSubstateHandler.enableUiSubstate]). Se deshabilita con `disableUiSubstate<T>()`, que no pide un valor.
     */
    public fun UiSubstate.enable(duration: Duration? = null) {
        if (duration == null) {
            enableUiSubstate(slotClass, this)
        } else {
            enableUiSubstate(slotClass, this, duration = duration)
        }
    }

    /**
     * Habilita este substate o, si ya está habilitado, lo reemplaza por este valor sin cerrarlo: para una hoja que
     * muestra un estado que cambia mientras está abierta ([enable] conserva el primer valor). Usa el slot de la clase
     * del valor, como [enable].
     */
    public fun UiSubstate.enableOrReplace() {
        replaceUiSubstate(slotClass, this)
    }

    /** El slot de este substate: la clase del valor. El cast no falla porque el valor es de su propia clase. */
    @Suppress("UNCHECKED_CAST")
    private val UiSubstate.slotClass: KClass<UiSubstate>
        get() = this::class as KClass<UiSubstate>

    /**
     * Deriva el substate [kClass] del estado: [derive] dice con qué valor queda habilitado en cada estado, o `null`
     * si queda deshabilitado. Se evalúa al declararlo y con cada cambio del estado, y habilita o reemplaza el valor
     * sin cerrarlo, así que una hoja abierta sigue abierta y se dibuja con lo nuevo. Es para un substate que solo
     * refleja el estado: nadie lo habilita a mano, y quien lo cierra cambia el estado que lo deriva. Por eso
     * [disableAllUiSubstates] no lo deja cerrado: cierra todos y vuelve a derivarlo, así que queda como lo pide el
     * estado.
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
     * Como el del handler, y después vuelve a derivar los substates derivados ([deriveUiSubstate]): cerrar todo cierra
     * los que se habilitan a mano, pero un substate derivado queda como lo pide el estado, que no cambió.
     */
    override fun disableAllUiSubstates() {
        substateHandler.disableAllUiSubstates()
        deriveUiSubstates()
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

/** Cuánto espera un intent a que se conecte el despacho antes de que Kore avise que nadie lo conectó. */
private val UNBOUND_INTENTS_WARNING_DELAY = 5.seconds

/** El scope del ViewModel, en el `main` de [dispatchers]. */
private fun newViewModelScope(dispatchers: DispatcherProvider): CoroutineScope = CoroutineScope(
    SupervisorJob() + dispatchers.main + CoroutineExceptionHandler { _, error ->
        UncaughtIntentErrors.report(error)
    },
)
