package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.keltam.kore.handler.DefaultIntentHandler
import com.keltam.kore.handler.LoaderHandler
import com.keltam.kore.handler.UiEffectHandler
import com.keltam.kore.handler.UiIntentHandler
import com.keltam.kore.handler.UiStateHandler
import com.keltam.kore.handler.UiSubstateHandler
import com.keltam.kore.handler.loaderHandler
import com.keltam.kore.handler.uiEffectHandler
import com.keltam.kore.handler.uiStateHandler
import com.keltam.kore.handler.uiSubstateHandler
import com.keltam.kore.handler.updateAtomically
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.Navigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Kore view model delegating state ([UiState]), intents ([UiIntent]), one-off effects ([UiEffect]), substates
 * ([UiSubstate]) and global loading ([LoaderHandler]) to their handlers. With [KoreModel], Kore generates dispatch
 * from each intent to its [Action] and binds it when Koin creates the view model ([bindKoreIntents]).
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
 * The private primary constructor receives the state and substate handlers, [viewModelScope] and [pendingWork]
 * before property initialization. Delegates need these early for substate timers, intent counting and derived
 * substates ([deriveUiSubstate]). Subclasses use the public constructor.
 *
 * ## Threading
 *
 * The view model runs on `main` from its original [DispatcherProvider], the app's main thread or the dispatcher
 * installed by `runKoreTest`. Each intent and [viewModelScope] launch already runs there.
 *
 * Any thread can send intents (`exec()`, [execUiIntent], [dispatch]), read or observe state ([uiState],
 * [uiStateFlow]), substates (`getUiSubstate`, `isUiSubstateEnabled`, `observeUiSubstate`), loading ([isLoading],
 * [isLoadingFlow]), effects ([collectUiEffects]) and [pendingWork], and use `AppSignal` (`send`, `receive`,
 * `onSignal`) and [UncaughtIntentErrors].
 *
 * Use `main` for construction including `init`, state changes, enabling, replacing or disabling substates, toggling
 * loading, sending effects, calling `singleJobHandler()` and [deriveUiSubstates]. Substate timers, derived substate
 * registrations and the active job rely on this confinement. State changes are atomic but subsequent derivation is
 * separate, so updates on another thread could leave stale substates. Compute on another dispatcher and update state
 * after returning.
 *
 * ```kotlin
 * val items = withContext(Dispatchers.Default) { parse(raw) }
 * setUiState { copy(items = items) }
 * ```
 *
 * ## State ownership
 *
 * View model actions update state. Delegation to [UiStateHandler] exposes [setUiState], [compareAndSetUiState] and
 * [updateUiState] as public contract members so tests and previews can prepare state. Screens read state and send
 * intents.
 */
public abstract class KoreViewModel<S : UiState, I : UiIntent, E : UiEffect> private constructor(
    savedStateHandle: SavedStateHandle,
    private val stateHandler: UiStateHandler<S>,
    private val scope: CoroutineScope,
    pendingWork: PendingWork,
    private val intentHandler: DefaultIntentHandler<I>,
    private val substateHandler: UiSubstateHandler = uiSubstateHandler(coroutineScope = scope),
    private val effectHandler: UiEffectHandler<E> = uiEffectHandler(),
) : ViewModel(viewModelScope = scope),
    PendingWorkOwner,
    UiStateHandler<S> by stateHandler,
    UiIntentHandler<I> by intentHandler,
    UiEffectHandler<E> by effectHandler,
    LoaderHandler by loaderHandler(),
    UiSubstateHandler by substateHandler {
        /**
         * State lives in memory. Kore neither saves it to nor restores it from [savedStateHandle]. A new view model
         * starts with [defaultUiState] and [isInitialized] false.
         *
         * @param savedStateHandle Handle passed to the view model and forwarded to [defaultUiState].
         * @param defaultUiState Initial state factory that can read route arguments from [savedStateHandle].
         */
        public constructor(
            savedStateHandle: SavedStateHandle,
            defaultUiState: SavedStateHandle.() -> S,
        ) : this(
            savedStateHandle = savedStateHandle,
            defaultUiState = defaultUiState,
            dispatchers = KoreDispatchers.provider,
        )

        /** Read [KoreDispatchers.provider] once so the scope and intent handler share a provider. */
        private constructor(
            savedStateHandle: SavedStateHandle,
            defaultUiState: SavedStateHandle.() -> S,
            dispatchers: DispatcherProvider,
            pendingWork: PendingWork = PendingWork(),
        ) : this(
            savedStateHandle = savedStateHandle,
            stateHandler = uiStateHandler(
                savedStateHandle = savedStateHandle,
                defaultUiState = defaultUiState,
            ),
            scope = newViewModelScope(dispatchers = dispatchers),
            pendingWork = pendingWork,
            intentHandler = DefaultIntentHandler(
                pendingWork = pendingWork,
                dispatchers = dispatchers,
            ),
        )

        /** Handle supplied at construction, possibly containing back stack entry arguments. */
        @KoreInternalApi
        public val koreSavedStateHandle: SavedStateHandle = savedStateHandle

        /** The generated destination consumes this entry's navigation commands. */
        @KoreInternalApi
        public var navigationHandledByHost: Boolean = false

        private val dispatchCapture = DispatchCapture(owner = this)
        private val navigationQueue = NavigationQueue()

        override fun E.send(): Unit = emitEffect(effect = this)

        override fun sendUiEffect(effect: E): Unit = emitEffect(effect = effect)

        private fun emitEffect(effect: E) {
            dispatchCapture.record(effect = effect)
            effectHandler.sendUiEffect(effect = effect)
        }

        /**
         * Each command reaches a single collector in emission order. A suspending receive takes only a notification.
         * Cancellation restores it and leaves the command at the head of the queue. A synchronous consumer dequeues
         * and applies the command without suspending.
         */
        public val navigationCommands: Flow<NavCommand> = navigationQueue.commands

        private var driverStateEncoder: ((S) -> String)? = null

        /** Installs the KSP-generated encoder for serializable state. */
        @KoreInternalApi
        public fun bindDriverState(encode: (S) -> String) {
            driverStateEncoder = encode
        }

        /** Encodes a state from this view model when its module was compiled with the driver. */
        @KoreInternalApi
        @Suppress("UNCHECKED_CAST")
        public fun driverStateJson(state: UiState = uiState): String? = driverStateEncoder?.invoke(state as S)

        private var driverEffectEncoder: ((E) -> String)? = null

        /** Installs the KSP-generated encoder for serializable effects. */
        @KoreInternalApi
        public fun bindDriverEffect(encode: (E) -> String) {
            driverEffectEncoder = encode
        }

        /** Encodes an effect captured from this view model, or returns null without an encoder. */
        @KoreInternalApi
        @Suppress("UNCHECKED_CAST")
        public fun driverEffectJson(effect: UiEffect): String? = driverEffectEncoder?.invoke(effect as E)

        /** Creates a navigator to queue commands outside generated dispatch. */
        @KoreInternalApi
        public fun navigatorForAction(
            viewModel: String,
            action: String,
            navigatesTo: Set<KClass<*>>,
            returnsResult: Set<KClass<*>>,
        ): Navigator = navigatorForAction(
            viewModel = viewModel,
            action = action,
            navigatesTo = navigatesTo,
            returnsResult = returnsResult,
            context = EmptyCoroutineContext,
        )

        /**
         * Creates a navigator with an action's contract. Generated dispatch passes its [context] to attribute
         * commands to this call even across dispatcher changes.
         */
        @KoreInternalApi
        public fun navigatorForAction(
            viewModel: String,
            action: String,
            navigatesTo: Set<KClass<*>>,
            returnsResult: Set<KClass<*>>,
            context: CoroutineContext,
        ): Navigator {
            val actionCapture = dispatchCapture.navigation(context = context)
            return Navigator(
                viewModel = viewModel,
                action = action,
                navigatesTo = navigatesTo.toSet(),
                returnsResult = returnsResult.toSet(),
            ) { command ->
                if (actionCapture != null) {
                    command.receipt = CompletableDeferred()
                    actionCapture.update { it.copy(commands = it.commands + command) }
                }
                navigationQueue.enqueue(command = command)
            }
        }

        /**
         * Each [deriveUiSubstate] registration runs again on every state change. Registered during construction and
         * only read afterward. Both operations run on `main` under the class threading rule, so no synchronization
         * is needed.
         */
        private val derivedUiSubstates = mutableListOf<(S) -> Unit>()

        /**
         * Counts pending intents from submission through completion, including child work. Tests await this count.
         */
        final override val pendingWork: PendingWork = pendingWork

        /**
         * View model scope passed to AndroidX via `ViewModel(scope)`. Outside the class,
         * `androidx.lifecycle.viewModelScope` returns a scope with the same context, `Job` and dispatcher.
         *
         * Uses `main` from the [DispatcherProvider] captured at construction ([KoreDispatchers.provider]). Timed
         * substates and `singleJobHandler()` therefore use the test dispatcher when installed. A
         * `CoroutineExceptionHandler` forwards uncaught exceptions to [UncaughtIntentErrors].
         */
        protected val viewModelScope: CoroutineScope = scope

        @OptIn(KoreInternalApi::class)
        private class IntentBinding<I : UiIntent>(
            val dispatcher: suspend (I) -> Unit,
            val decoder: KoreIntentDecoder<I>?,
            val acceptsResult: (Any) -> Boolean,
        )

        /**
         * Koin binds dispatch and decoding after construction. Earlier intents wait for binding.
         */
        private val koreIntentBinding = CompletableDeferred<IntentBinding<I>>()

        /**
         * Whether [warnIfNeverBound] has scheduled a warning. Atomic `compareAndSet` on a `MutableStateFlow` ensures
         * at most one warning per view model.
         */
        private val unboundWarningScheduled = MutableStateFlow(value = false)

        // Keep this after all properties. With immediate dispatch the intent reader starts here
        // and accesses the properties above.
        init {
            @OptIn(KoreInternalApi::class)
            initialize(
                scope = viewModelScope,
                handle = ::handleIntent,
            )
        }

        /**
         * Binds intent dispatch once. The generated Koin module calls this when creating a [KoreModel], before the
         * screen sends its first intent. Tests constructing a view model manually pass the generated
         * `dispatch<ViewModel>Intent`. This requires `@OptIn(KoreInternalApi::class)` and is outside the screen's
         * responsibilities.
         *
         * If dispatch remains unbound five seconds after an intent arrives, Kore reports one [IllegalStateException]
         * to [UncaughtIntentErrors]. Intents keep waiting for binding.
         */
        @KoreInternalApi
        public fun bindKoreIntents(dispatcher: suspend (I) -> Unit) {
            bindKoreIntents(
                decoder = null,
                dispatcher = dispatcher,
            )
        }

        /** Binds the generated decoder and dispatcher in one operation. */
        @KoreInternalApi
        public fun bindKoreIntents(
            decoder: KoreIntentDecoder<I>?,
            dispatcher: suspend (I) -> Unit,
        ) {
            bindKoreIntents(
                decoder = decoder,
                acceptsResult = { false },
                dispatcher = dispatcher,
            )
        }

        /** Also binds the generated navigation result check. */
        @KoreInternalApi
        public fun bindKoreIntents(
            decoder: KoreIntentDecoder<I>?,
            acceptsResult: (Any) -> Boolean,
            dispatcher: suspend (I) -> Unit,
        ) {
            check(
                value = koreIntentBinding.complete(
                    value = IntentBinding(
                        dispatcher = dispatcher,
                        decoder = decoder,
                        acceptsResult = acceptsResult,
                    ),
                ),
            ) {
                "Kore already bound intents for ${this::class.simpleName}"
            }
        }

        /** Checks the generated contract before sending a result through the intent queue. */
        @KoreInternalApi
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        public fun enqueueKoreResult(result: Any): Boolean {
            if (!koreIntentBinding.isCompleted || !koreIntentBinding.getCompleted().acceptsResult(result)) {
                return false
            }
            @Suppress("UNCHECKED_CAST")
            execUiIntent(intent = result as I)
            return true
        }

        override fun I.exec(): Unit = execUiIntent(intent = this)

        /**
         * Queues [intent] for Kore dispatch. Final so typed submission and [dispatch] share one handler and one
         * queue turn per intent.
         */
        final override fun execUiIntent(intent: I): Unit = intentHandler.execUiIntent(intent = intent)

        /**
         * Sends a serialized intent through the same queue as [exec] and [execUiIntent]. Koin binds the decoder at
         * construction when the sealed root and concrete leaves have `@Serializable` and the module includes
         * `kotlinx-serialization-json`. Decoding looks up the serializer generated by the Kotlin serialization
         * plugin.
         *
         * The Kore spec exposes decoder availability in `dispatchable`, each concrete variant's serial name in
         * `type` and the type handled by the action in `action.handles`. Build JSON with the keys in `fields`, which
         * respect `@SerialName` and omit `@Transient` properties. The generated decoder disables `@JsonNames`
         * aliases. Fields marked `required: false` are optional.
         *
         * Missing decoders or serializers, unknown types and incompatible JSON send a [KoreIntentDecodingException]
         * to [UncaughtIntentErrors]. After decoding and before calling the action in the same queue turn, Kore
         * validates supplied fields against `inputSchema`. Omitted fields use trusted defaults and skip validation.
         * Violations send a [KoreIntentValidationException] with JSON Pointer paths to [UncaughtIntentErrors].
         * [exec] and [execUiIntent] dispatch Kotlin values directly.
         *
         * @param type Serial name of the concrete intent.
         * @param json JSON object containing intent fields. Use `{}` for an empty object. The generated decoder
         * represents polymorphic fields as `["serialName", {…}]`. Kore validates serializable sealed variants. Open
         * polymorphic variants skip validation. KSP warns about constrained subclasses found in the module.
         */
        public fun dispatch(
            type: String,
            json: String,
        ): Unit = intentHandler.enqueue {
            decodeIntent(
                type = type,
                json = json,
            )
        }

        /**
         * Queues a text intent and awaits the result for [timeout], including queue time. A timeout before
         * processing invalidates the turn and allows retry. Once processing starts, a timeout returns the state and
         * captured emissions with [KoreDispatchTimeoutException]. Avoid retrying then because the intent continues
         * running and failures reach [UncaughtIntentErrors].
         *
         * [beforeAction] validates dispatch at the start of the turn before decoding.
         * ViewModel cancellation returns the queue snapshot. Caller cancellation still propagates.
         * Capture includes effects from the action and its structured work on the action dispatcher.
         * After an explicit switch such as `withContext(Dispatchers.Main)`, effects reach their usual consumer
         * outside the result. Capture resumes on return. Commands from the action's [Navigator] remain attributed
         * to this dispatch and queue as usual.
         */
        @KoreInternalApi
        public suspend fun dispatchAwaiting(
            type: String,
            json: String,
            timeout: Duration,
            beforeAction: suspend () -> Unit = {},
        ): KoreDispatchResult = AwaitingDispatch(
            scope = scope,
            intentHandler = intentHandler,
            dispatchCapture = dispatchCapture,
        ) { uiState }.await(timeout = timeout) {
            decodeIntent(
                type = type,
                json = json,
                beforeAction = beforeAction,
            )
        }

        @OptIn(KoreInternalApi::class)
        private suspend fun decodeIntent(
            type: String,
            json: String,
            beforeAction: suspend () -> Unit = {},
        ): I {
            val decoder = awaitIntentBinding().decoder
            try {
                beforeAction()
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                throw BeforeActionFailure(failure = error)
            }
            if (decoder == null) {
                throw KoreIntentDecodingException(
                    type = type,
                    message = "The view model has no intent decoder",
                )
            }
            return try {
                decoder.decode(
                    type = type,
                    json = json,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: KoreIntentValidationException) {
                throw error
            } catch (error: KoreIntentDecodingException) {
                throw error
            } catch (error: Exception) {
                throw KoreIntentDecodingException(
                    type = type,
                    message = "Could not decode the intent",
                    cause = error,
                )
            }
        }

        private suspend fun handleIntent(intent: I) {
            awaitIntentBinding().dispatcher(intent)
        }

        private suspend fun awaitIntentBinding(): IntentBinding<I> {
            if (!koreIntentBinding.isCompleted) {
                warnIfNeverBound()
            }
            return koreIntentBinding.await()
        }

        /**
         * Warns [UncaughtIntentErrors] once if dispatch remains unbound after [UNBOUND_INTENTS_WARNING_DELAY].
         * Otherwise intents could silently wait forever in manually constructed view models or tests missing
         * [bindKoreIntents]. The delay accommodates `init` intents sent before Koin binds dispatch. Waiting in
         * [viewModelScope] uses the test clock in tests and stays outside [pendingWork].
         */
        private fun warnIfNeverBound() {
            if (!unboundWarningScheduled.compareAndSet(
                    expect = false,
                    update = true,
                )
            ) {
                return
            }
            viewModelScope.launch {
                val bound = withTimeoutOrNull(timeout = UNBOUND_INTENTS_WARNING_DELAY) { koreIntentBinding.await() }
                if (bound == null) {
                    UncaughtIntentErrors.report(
                        error = IllegalStateException(
                            "${this@KoreViewModel::class.simpleName} is receiving intents " +
                                "but bindKoreIntents was never called. " +
                                "Intents will stay queued until dispatch is bound.",
                        ),
                    )
                }
            }
        }

        /**
         * Enables this substate in its runtime class slot. Even `val sheet: SessionUiSubstate =
         * SessionUiSubstate.ConfirmClose` uses the `ConfirmClose` slot observed by `observeUiSubstate`. To use a
         * supertype slot, pass its `KClass` to [enableUiSubstate].
         *
         * Without [duration], an enabled slot keeps its value. With [duration], replaces the value, restarts the
         * timer and disables the slot on expiry (see [UiSubstateHandler.enableUiSubstate]). Use
         * `disableUiSubstate<T>()` without a value to disable it.
         */
        public fun UiSubstate.enable(duration: Duration? = null) {
            if (duration == null) {
                enableUiSubstate(
                    kClass = slotClass,
                    value = this,
                )
            } else {
                enableUiSubstate(
                    kClass = slotClass,
                    value = this,
                    duration = duration,
                )
            }
        }

        /**
         * Enables this substate or updates it without closing an open sheet. Like [enable], uses the runtime class
         * slot. Use this for changing content since [enable] keeps the initial value.
         */
        public fun UiSubstate.enableOrReplace() {
            replaceUiSubstate(
                kClass = slotClass,
                value = this,
            )
        }

        /** The runtime class defines the slot, so casting the value to its own class is safe. */
        @Suppress("UNCHECKED_CAST")
        private val UiSubstate.slotClass: KClass<UiSubstate>
            get() = this::class as KClass<UiSubstate>

        /**
         * Derives substate [kClass] from state. [derive] returns the enabled value or `null` to disable it. Runs at
         * registration and on each state change, updating an open sheet in place.
         *
         * Register in the view model's `init`. Let state alone control the substate and change state to close it.
         * [disableAllUiSubstates] recomputes derived values after closing everything. If [derive] reads external
         * inputs such as another substate, call [deriveUiSubstates] when they change.
         */
        protected fun <T : UiSubstate> deriveUiSubstate(
            kClass: KClass<T>,
            derive: (S) -> T?,
        ) {
            val apply: (S) -> Unit = { state ->
                val value = derive(state)
                if (value == null) {
                    disableUiSubstate(kClass = kClass)
                } else {
                    replaceUiSubstate(
                        kClass = kClass,
                        value = value,
                    )
                }
            }
            derivedUiSubstates += apply
            apply(uiState)
        }

        /** Recomputes derived substates ([deriveUiSubstate]) from current state. */
        protected fun deriveUiSubstates() {
            if (derivedUiSubstates.isEmpty()) {
                return
            }
            val state = uiState
            derivedUiSubstates.forEach { apply -> apply(state) }
        }

        /**
         * Closes manually enabled substates through the handler, then recomputes derived ones ([deriveUiSubstate])
         * from unchanged state.
         */
        override fun disableAllUiSubstates() {
            substateHandler.disableAllUiSubstates()
            deriveUiSubstates()
        }

        /**
         * Sets [uiState] through [compareAndSetUiState] so only actual changes refresh derived substates. The
         * handler alone would skip derivation.
         */
        override fun setUiState(uiState: S) {
            updateUiState { uiState }
        }

        /**
         * Delegates to the handler and refreshes derived substates ([deriveUiSubstate]) when state changes ([update]
         * differs from [expect]). [setUiState], [updateUiState] and `setUiState { }` all follow this path. Call from
         * `main` because only the handler's `compareAndSet` is atomic. Derivation follows separately.
         */
        override fun compareAndSetUiState(
            expect: S,
            update: S,
        ): Boolean {
            if (!stateHandler.compareAndSetUiState(
                    expect = expect,
                    update = update,
                )
            ) {
                return false
            }
            if (update != expect) {
                deriveUiSubstates()
            }
            return true
        }

        /** The handler's own [compareAndSetUiState] would skip derived substates. */
        override fun updateUiState(reducer: S.() -> S) {
            updateAtomically(reducer = reducer)
        }

        /**
         * Atomically updates current state through [UiStateHandler.updateUiState]. Concurrent changes cause [reduce]
         * to run again on the new state. Keep [reduce] pure and non-suspending. Finish requests or reads before
         * reducing.
         *
         * ```kotlin
         * val items = repository.load()
         * setUiState { copy(items = items) }
         * ```
         */
        public fun <T : UiState> UiStateHandler<T>.setUiState(reduce: T.() -> T): Unit = updateUiState(reducer = reduce)
    }

/** How long an intent waits for dispatch binding before Kore warns. */
private val UNBOUND_INTENTS_WARNING_DELAY = 5.seconds

/** View model scope running on `main` from [dispatchers]. */
private fun newViewModelScope(dispatchers: DispatcherProvider): CoroutineScope = CoroutineScope(
    context = SupervisorJob() + dispatchers.main + CoroutineExceptionHandler { _, error ->
        UncaughtIntentErrors.report(error = error)
    },
)
