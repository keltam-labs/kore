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
 * Una preview de una pantalla hecha con [Stateful], sin ViewModel ni Koin: cada `Stateful` de [content] usa
 * [uiState] como estado, empieza con los substates de [substates] habilitados y atiende los intents de [intents].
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
 * No aplica tema: la app envuelve la preview con el suyo. `OnInit { }` no corre en una preview, y `OnUiEffect { }`
 * no recibe nada.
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
                .apply(
                    block = intents,
                ).handlers
                .toMap() as Map<KClass<*>, PreviewIntentHandler>,
        )
    }
    CompositionLocalProvider(
        value = LocalScreenPreview provides data,
        content = content,
    )
}

/** Si se está dibujando dentro de un [ScreenPreview]. */
@Composable
public fun isPreview(): Boolean = screenPreviewData() != null

/** Los substates con que empieza una [ScreenPreview]. */
public class UiSubstatePreviewBuilder internal constructor() {
    internal val substates = mutableMapOf<KClass<out UiSubstate>, UiSubstate>()

    /** Empieza con el substate [kClass] habilitado con [value]. */
    public fun <E : UiSubstate> enable(
        kClass: KClass<E>,
        value: E,
    ) {
        substates[kClass] = value
    }

    /** Empieza con este substate habilitado, en el slot de su clase. */
    public fun UiSubstate.enable() {
        substates[this::class] = this
    }
}

/** Lo que hace cada intent en una [ScreenPreview]; los que no se declaran no hacen nada. */
public class UiIntentPreviewBuilder<S : UiState> internal constructor() {
    internal val handlers = mutableMapOf<KClass<*>, suspend UiIntentScope<S>.(UiIntent) -> Unit>()

    /** Cuando llega un intent de la clase [kClass] (la exacta, no un supertipo), corre [handle]. */
    public fun <I : UiIntent> on(
        kClass: KClass<I>,
        handle: suspend UiIntentScope<S>.(I) -> Unit,
    ) {
        @Suppress("UNCHECKED_CAST")
        handlers[kClass] = handle as suspend UiIntentScope<S>.(UiIntent) -> Unit
    }

    /** Cuando llega un intent de la clase [I] (la exacta, no un supertipo), corre [handle]. */
    public inline fun <reified I : UiIntent> on(noinline handle: suspend UiIntentScope<S>.(I) -> Unit) {
        on(
            kClass = I::class,
            handle = handle,
        )
    }
}

/** El receptor de lo que hace un intent en una [ScreenPreview]: cambia el estado y los substates de la preview. */
public class UiIntentScope<S : UiState> internal constructor(
    private val stateHandler: UiStateHandler<S>,
    substateHandler: UiSubstateHandler,
) : UiSubstateHandler by substateHandler {
    /** El estado actual de la preview. */
    public val uiState: S get() = stateHandler.uiState

    /** Cambia el estado de la preview. */
    public fun setUiState(reduce: S.() -> S) {
        stateHandler.updateUiState(reducer = reduce)
    }

    /** Habilita este substate en el slot de su clase; con [duration], se cierra solo al pasar ese tiempo. */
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
 * El handler de un [Stateful] dentro de un [ScreenPreview]: tiene los handlers de un `KoreViewModel`, con el estado
 * y los substates de la preview, y atiende cada intent con lo que la preview declaró para su clase.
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
