package com.gucodero.kore.test

import com.gucodero.kore.DispatcherProvider
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.PendingWork
import com.gucodero.kore.PendingWorkOwner
import com.gucodero.kore.handler.UiEffect
import com.gucodero.kore.handler.UiEffectHandler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Corre un test de ViewModel: es `runTest` con [KoreDispatchers.provider] cambiado, mientras dura [testBody], por
 * uno con un `UnconfinedTestDispatcher` en `main`, con el reloj del test (`testScheduler`). Al terminar, aunque el
 * test falle, deja el proveedor que había.
 *
 * ```kotlin
 * @Test
 * fun givenSession_whenClose_thenSendsClosed() = runKoreTest {
 *     val viewModel = SessionViewModel(SavedStateHandle(), FakeSessions())
 *     viewModel.bindKoreIntents { intent -> dispatchSessionViewModelIntent(viewModel, intent) }
 *
 *     viewModel.execUiIntent(SessionUiIntent.Close)
 *     awaitIdle(viewModel)
 *
 *     assertEquals(SessionUiState(open = false), viewModel.uiState)
 * }
 * ```
 *
 * El ViewModel se construye dentro del bloque: lee el proveedor al construirse y lo usa toda su vida. Con ese
 * proveedor:
 *
 * - Cada intent empieza a correr dentro de `execUiIntent`, sin avanzar el reloj, hasta su primera suspensión.
 * - El `viewModelScope` y lo que corre en él (los substates temporizados, `singleJobHandler()`) usan el reloj del
 *   test: `advanceTimeBy` y `runCurrent` los avanzan, y `runTest` salta sus `delay` cuando el test espera.
 * - No fija un hilo: tras suspender, la corrutina sigue en el hilo que la reanuda (después de un
 *   `withContext(Dispatchers.Default)`, en uno de `Default`). Para comprobar qué corre en `main` hace falta
 *   instalar a mano un [DispatcherProvider] con un dispatcher propio, distinto del de `runTest`.
 * - No instala `Dispatchers.Main`: Kore no lo usa. Solo lo necesita el código propio que lance en `Dispatchers.Main`
 *   directamente; ese test llama a `Dispatchers.setMain(StandardTestDispatcher())` antes y a
 *   `Dispatchers.resetMain()` al terminar.
 *
 * Al terminar el bloque, `runTest` corre lo que quede pendiente en el reloj del test: una corrutina del
 * `viewModelScope` que repite un `delay` para siempre (un sondeo) no lo deja terminar, así que el test cancela antes
 * el `viewModelScope`. [KoreDispatchers.provider] es uno solo para todo el proceso: los tests que lo cambian no corren
 * en paralelo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun runKoreTest(testBody: suspend TestScope.() -> Unit): TestResult = runTest {
    // El proveedor se cambia y se restaura dentro del bloque de runTest, no alrededor: en js y wasmJs runTest devuelve
    // una promesa, y un finally de fuera restauraría el proveedor antes de que el test corra.
    val previous = KoreDispatchers.provider
    KoreDispatchers.provider = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
    try {
        testBody()
    } finally {
        KoreDispatchers.provider = previous
    }
}

/**
 * Espera a que [owner] (un `KoreViewModel`) no tenga intents en curso ([PendingWork]): cada intent cuenta desde que
 * se envía hasta que termina su corrutina, con lo que lanzó dentro. Si al pasar [timeout] sigue con trabajo, falla
 * con un `AssertionError` que lo dice y sugiere la causa más común: un ViewModel construido a mano sin
 * `bindKoreIntents`, cuyos intents esperan sin atenderse.
 *
 * Si ya está ocioso, vuelve sin suspender. Si no, espera con el reloj real, porque el intent puede estar esperando a
 * otro hilo (un `withContext(Dispatchers.Default)`) y con el reloj del test el plazo vencería enseguida. Mientras
 * espera, el test queda suspendido y `runTest` avanza el reloj del test, así que un substate temporizado puede vencer
 * entretanto: para comprobarlo antes de que venza, el test lo mira antes de esperar.
 */
public suspend fun awaitIdle(owner: PendingWorkOwner, timeout: Duration = DEFAULT_AWAIT_TIMEOUT) {
    if (owner.pendingWork.isIdle) return
    val idle = withContext(Dispatchers.Default) {
        withTimeoutOrNull(timeout) { owner.pendingWork.awaitIdle() }
    }
    if (idle == null) {
        throw AssertionError(
            "${owner::class.simpleName} sigue con intents en curso después de esperar $timeout " +
                "(¿falta llamar a bindKoreIntents?)",
        )
    }
}

/**
 * Espera a que se cumpla [condition], que lee lo que el test espera ver: el estado del ViewModel, un efecto recibido,
 * un error que llegó a `UncaughtIntentErrors`, una señal escuchada. Si al pasar [timeout] no se cumplió, falla con un
 * `AssertionError` que lo dice.
 *
 * Si ya se cumple, vuelve sin suspender. Si no, la vuelve a evaluar cada pocos milisegundos con el reloj real, desde
 * un hilo de `Dispatchers.Default`, por lo mismo que [awaitIdle]. Sirve para lo que no cuenta como intent en curso,
 * como lo que el ViewModel lanza aparte en su `viewModelScope`; para esperar a que terminen los intents, [awaitIdle]
 * dice mejor qué falló.
 */
public suspend fun awaitCondition(timeout: Duration = DEFAULT_AWAIT_TIMEOUT, condition: () -> Boolean) {
    if (condition()) return
    val met = withContext(Dispatchers.Default) {
        withTimeoutOrNull(timeout) {
            while (!condition()) delay(POLL_INTERVAL)
        }
    }
    if (met == null) throw AssertionError("La condición de awaitCondition no se cumplió después de esperar $timeout")
}

/**
 * Empieza a recibir los efectos de [handler] (un `KoreViewModel`) hasta que termine el test, y devuelve la lista que
 * los va juntando en el orden en que llegan.
 *
 * ```kotlin
 * val effects = collectUiEffects(viewModel)
 * viewModel.execUiIntent(SessionUiIntent.Close)
 * awaitIdle(viewModel)
 * assertEquals(listOf<SessionUiEffect>(SessionUiEffect.Closed), effects)
 * ```
 *
 * Recibe en el `backgroundScope` del test con un `UnconfinedTestDispatcher` del reloj del test, así que cada efecto
 * queda en la lista en cuanto se envía, sin avanzar el reloj, y los que se enviaron antes de llamarla llegan enseguida
 * porque esperaban a que alguien los recibiera. Cada efecto se entrega una sola vez: si el test colecta además con
 * `viewModel.collectUiEffects { }`, se los repartiría con esta lista.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public fun <E : UiEffect> TestScope.collectUiEffects(handler: UiEffectHandler<E>): List<E> {
    val effects = mutableListOf<E>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        handler.collectUiEffects { effect -> effects += effect }
    }
    return effects
}

private class TestDispatchers(dispatcher: CoroutineDispatcher) : DispatcherProvider {
    override val main: CoroutineDispatcher = dispatcher
}

private val DEFAULT_AWAIT_TIMEOUT = 10.seconds

private val POLL_INTERVAL = 5.milliseconds
