package com.keltam.kore.navigation

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

@OptIn(KoreInternalApi::class)
class NavigatorTest {
    @Test
    fun `conserva todas las órdenes antes del primer colector y las entrega una sola vez`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction("Model", "abrir", setOf(Route::class), setOf(String::class))
        repeat(65) {
            nav.navigate(Route) {
                singleTop()
                restoreStack()
                popUpTo<Route>(inclusive = true)
            }
        }
        nav.back("guardado")
        nav.backTo<Route>(inclusive = true)
        nav.replaceAll(Route)

        val options = NavOptions(true, true, NavOptions.PopUpTo(Route::class, true))
        assertEquals(
            List(65) { NavCommand.Navigate("Model", "abrir", Route, options) } + listOf(
                NavCommand.Back("Model", "abrir", "guardado"),
                NavCommand.BackTo("Model", "abrir", Route::class, true),
                NavCommand.ReplaceAll("Model", "abrir", Route),
            ),
            vm.navigationCommands.take(68).toList(),
        )
        vm.navigatorForAction("Model", "volver", emptySet(), emptySet()).back()
        assertEquals(NavCommand.Back("Model", "volver", null), vm.navigationCommands.first())
    }

    @Test
    fun `al cancelar entre órdenes el siguiente colector recibe solo la pendiente`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction("Model", "volver", emptySet(), setOf(String::class))
        nav.back("primera")
        nav.back("segunda")

        val received = mutableListOf<NavCommand>()
        launch {
            vm.navigationCommands.collect {
                received += it
                currentCoroutineContext().cancel()
            }
        }.join()

        assertEquals(listOf<NavCommand>(NavCommand.Back("Model", "volver", "primera")), received)
        nav.back("tercera")
        assertEquals(
            listOf("segunda", "tercera").map { NavCommand.Back("Model", "volver", it) },
            vm.navigationCommands.take(2).toList(),
        )
    }

    @Test
    fun `al cancelar justo al recibir el siguiente colector conserva la cabeza de la cola`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction("Model", "volver", emptySet(), setOf(String::class))
        val received = mutableListOf<NavCommand>()
        val collector = launch(
            StandardTestDispatcher(testScheduler),
            start = CoroutineStart.UNDISPATCHED,
        ) {
            vm.navigationCommands.collect { received += it }
        }

        // El primer envío despierta al colector suspendido y queda en el dispatcher hasta que ceda el test.
        nav.back("primera")
        nav.back("segunda")
        collector.cancelAndJoin()

        assertEquals(emptyList(), received)
        assertEquals(
            listOf("primera", "segunda").map { NavCommand.Back("Model", "volver", it) },
            vm.navigationCommands.take(2).toList(),
        )
        nav.back("tercera")
        assertEquals(NavCommand.Back("Model", "volver", "tercera"), vm.navigationCommands.first())
    }

    @Test
    fun `rechaza rutas y resultados fuera del contrato de cada acción`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction("Model", "cerrar", setOf(Route::class), emptySet())
        val failures: List<Navigator.() -> Unit> = listOf(
            { navigate(OtherRoute) },
            { navigate(Route) { popUpTo<OtherRoute>() } },
            { backTo<OtherRoute>() },
            { replaceAll(OtherRoute) },
            { back(OtherRoute) },
        )
        failures.forEach { command ->
            val error = assertFailsWith<UndeclaredNavigationException> { nav.command() }
            assertContains(error.message.orEmpty(), "Model.cerrar")
            assertContains(error.message.orEmpty(), "OtherRoute")
        }
        nav.back()
        assertEquals(NavCommand.Back("Model", "cerrar", null), vm.navigationCommands.first())
    }

    @Test
    fun `informa los incumplimientos como errores de la acción`() = runKoreTest {
        val vm = Model()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors += it }
        try {
            vm.bindKoreIntents {
                vm.navigatorForAction("Model", "abrir", emptySet(), emptySet()).navigate(Route)
            }
            vm.execUiIntent(Intent)
            vm.pendingWork.awaitIdle()
            val error = assertIs<UndeclaredNavigationException>(errors.single())
            assertContains(error.message.orEmpty(), "Model.abrir")
            assertContains(error.message.orEmpty(), "navigatesTo")
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    private object Route

    private object OtherRoute

    private object Intent : UiIntent

    private object State : UiState

    private class Model : KoreViewModel<State, Intent, UiEffect>(SavedStateHandle(), { State })
}
