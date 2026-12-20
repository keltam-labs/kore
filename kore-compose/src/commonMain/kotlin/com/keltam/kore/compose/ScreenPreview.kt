package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UiSubstate
import com.keltam.kore.handler.LoaderHandler
import com.keltam.kore.handler.UiEffectHandler
import com.keltam.kore.handler.UiIntentHandler
import com.keltam.kore.handler.UiStateHandler
import com.keltam.kore.handler.UiSubstateHandler
import com.keltam.kore.handler.loaderHandler
import com.keltam.kore.handler.uiEffectHandler
import com.keltam.kore.handler.uiIntentHandler
import com.keltam.kore.handler.uiStateHandler
import com.keltam.kore.handler.uiSubstateHandler
import kotlinx.coroutines.CoroutineScope
import kotlin.reflect.KClass
import kotlin.time.Duration

/**
 * Previews a [Stateful] screen without a view model or Koin. Each `Stateful` in [content] uses [uiState], starts
 * with [substates] enabled and handles [intents].
 *
 * ```kotlin
 * @Preview
 * @Composable
 * fun SessionScreenPreview() = AppTheme {
 *     ScreenPreview(
 *         uiState = SessionUiState(open = true),
 *         substates = { SessionUiSubstate.ConfirmClose.enable() },
 *         intents = { on<SessionUiIntent.Close> { setUiState { copy(open = false) } } },
 *     ) {
 *         SessionScreen()
 *     }
 * }
 * ```
 *
 * Wrap the preview in the app theme. `OnInit { }` is skipped and `OnUiEffect { }` receives nothing.
 */
@Composable
public fun <S : UiState> ScreenPreview(
    uiState: S,
    substates: UiSubstatePreviewBuilder.() -> Unit = {},
    intents: UiIntentPreviewBuilder<S>.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val data = remember(key1 = uiState) {
        @Suppress("UNCHECKED_CAST")
        ScreenPreviewData(
            uiState = uiState,
            substates = UiSubstatePreviewBuilder().apply(block = substates).substates.toMap(),
            intents = UiIntentPreviewBuilder<S>()
                .apply(block = intents)
                .handlers
                .toMap() as Map<KClass<*>, PreviewIntentHandler>,
        )
    }
    CompositionLocalProvider(
        value = LocalScreenPreview provides data,
        content = content,
    )
}

/** Whether rendering inside a [ScreenPreview]. */
@Composable
public fun isPreview(): Boolean = screenPreviewData() != null

/** Initial substates for a [ScreenPreview]. */
public class UiSubstatePreviewBuilder internal constructor() {
    internal val substates = mutableMapOf<KClass<out UiSubstate>, UiSubstate>()

    /** Starts with substate [kClass] enabled with [value]. */
    public fun <E : UiSubstate> enable(
        kClass: KClass<E>,
        value: E,
    ) {
        substates[kClass] = value
    }

    /** Starts with this substate enabled in its class slot. */
    public fun UiSubstate.enable() {
        substates[this::class] = this
    }
}

/** Intent handlers for a [ScreenPreview]. Undeclared intents do nothing. */
public class UiIntentPreviewBuilder<S : UiState> internal constructor() {
    internal val handlers = mutableMapOf<KClass<*>, suspend UiIntentScope<S>.(UiIntent) -> Unit>()

    /** Runs [handle] for intents whose exact class is [kClass]. Supertypes do not match. */
    public fun <I : UiIntent> on(
        kClass: KClass<I>,
        handle: suspend UiIntentScope<S>.(I) -> Unit,
    ) {
        @Suppress("UNCHECKED_CAST")
        handlers[kClass] = handle as suspend UiIntentScope<S>.(UiIntent) -> Unit
    }

    /** Runs [handle] for intents whose exact class is [I]. Supertypes do not match. */
    public inline fun <reified I : UiIntent> on(noinline handle: suspend UiIntentScope<S>.(I) -> Unit) {
        on(
            kClass = I::class,
            handle = handle,
        )
    }
}

/** Receiver for a [ScreenPreview] intent handler that updates preview state and substates. */
public class UiIntentScope<S : UiState> internal constructor(
    private val stateHandler: UiStateHandler<S>,
    substateHandler: UiSubstateHandler,
) : UiSubstateHandler by substateHandler {
    /** Current preview state. */
    public val uiState: S get() = stateHandler.uiState

    /** Updates preview state. */
    public fun setUiState(reduce: S.() -> S) {
        stateHandler.updateUiState(reducer = reduce)
    }

    /** Enables this substate in its class slot, optionally closing it after [duration]. */
    public fun UiSubstate.enable(duration: Duration? = null) {
        @Suppress("UNCHECKED_CAST")
        val kClass = this::class as KClass<UiSubstate>
        if (duration == null) {
            enableUiSubstate(
                kClass = kClass,
                value = this,
            )
        } else {
            enableUiSubstate(
                kClass = kClass,
                value = this,
                duration = duration,
            )
        }
    }
}

private typealias PreviewIntentHandler = suspend UiIntentScope<UiState>.(UiIntent) -> Unit

internal class ScreenPreviewData(
    val uiState: UiState,
    val substates: Map<KClass<out UiSubstate>, UiSubstate>,
    val intents: Map<KClass<*>, PreviewIntentHandler>,
)

private val LocalScreenPreview = staticCompositionLocalOf<ScreenPreviewData?> { null }

@Composable
internal fun screenPreviewData(): ScreenPreviewData? = LocalScreenPreview.current

/**
 * Handler for [Stateful] inside [ScreenPreview]. Uses the handlers of a `KoreViewModel` with preview state and
 * substates and dispatches each intent to the preview handler for its class.
 */
internal class PreviewHandler private constructor(
    data: ScreenPreviewData,
    coroutineScope: CoroutineScope,
    private val stateHandler: UiStateHandler<UiState>,
    private val substates: UiSubstateHandler,
    intents: UiIntentHandler<UiIntent>,
) : UiStateHandler<UiState> by stateHandler,
    UiSubstateHandler by substates,
    UiIntentHandler<UiIntent> by intents,
    UiEffectHandler<UiEffect> by uiEffectHandler(),
    LoaderHandler by loaderHandler() {
        constructor(data: ScreenPreviewData, coroutineScope: CoroutineScope) : this(
            data = data,
            coroutineScope = coroutineScope,
            stateHandler = uiStateHandler(savedStateHandle = SavedStateHandle()) { data.uiState },
            substates = uiSubstateHandler(coroutineScope = coroutineScope),
            intents = uiIntentHandler(),
        )

        init {
            data.substates.forEach { (kClass, value) ->
                @Suppress("UNCHECKED_CAST")
                substates.enableUiSubstate(
                    kClass = kClass as KClass<UiSubstate>,
                    value = value,
                )
            }
            val scope = UiIntentScope(
                stateHandler = stateHandler,
                substateHandler = substates,
            )
            @OptIn(KoreInternalApi::class)
            intents.initialize(scope = coroutineScope) { intent -> data.intents[intent::class]?.invoke(scope, intent) }
        }
    }
