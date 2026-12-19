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
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "abrir",
            navigatesTo = setOf(element = Route::class),
            returnsResult = setOf(element = String::class),
        )
        repeat(times = 65) {
            nav.navigate(route = Route) {
                singleTop()
                restoreStack()
                popUpTo<Route>(inclusive = true)
            }
        }
        nav.back(result = "guardado")
        nav.backTo<Route>(inclusive = true)
        nav.replaceAll(route = Route)

        val options =
            NavOptions(
                singleTop = true,
                restoreStack = true,
                popUpTo = NavOptions.PopUpTo(
                    route = Route::class,
                    inclusive = true,
                ),
            )
        assertEquals(
            expected =
                List(size = 65) {
                    NavCommand.Navigate(
                        viewModel = "Model",
                        action = "abrir",
                        route = Route,
                        options = options,
                    )
                } + listOf(
                    NavCommand.Back(
                        viewModel = "Model",
                        action = "abrir",
                        result = "guardado",
                    ),
                    NavCommand.BackTo(
                        viewModel = "Model",
                        action = "abrir",
                        route = Route::class,
                        inclusive = true,
                    ),
                    NavCommand.ReplaceAll(
                        viewModel = "Model",
                        action = "abrir",
                        route = Route,
                    ),
                ),
            actual = vm.navigationCommands.take(count = 68).toList(),
        )
        vm
            .navigatorForAction(
                viewModel = "Model",
                action = "volver",
                navigatesTo = emptySet(),
                returnsResult = emptySet(),
            ).back()
        assertEquals(
            expected = NavCommand.Back(
                viewModel = "Model",
                action = "volver",
                result = null,
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `al cancelar entre órdenes el siguiente colector recibe solo la pendiente`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "volver",
            navigatesTo = emptySet(),
            returnsResult = setOf(element = String::class),
        )
        nav.back(result = "primera")
        nav.back(result = "segunda")

        val received = mutableListOf<NavCommand>()
        launch {
            vm.navigationCommands.collect {
                received += it
                currentCoroutineContext().cancel()
            }
        }.join()

        assertEquals(
            expected = listOf<NavCommand>(
                element = NavCommand.Back(
                    viewModel = "Model",
                    action = "volver",
                    result = "primera",
                ),
            ),
            actual = received,
        )
        nav.back(result = "tercera")
        assertEquals(
            expected = listOf("segunda", "tercera").map {
                NavCommand.Back(
                    viewModel = "Model",
                    action = "volver",
                    result = it,
                )
            },
            actual = vm.navigationCommands.take(count = 2).toList(),
        )
    }

    @Test
    fun `al cancelar justo al recibir el siguiente colector conserva la cabeza de la cola`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "volver",
            navigatesTo = emptySet(),
            returnsResult = setOf(element = String::class),
        )
        val received = mutableListOf<NavCommand>()
        val collector = launch(
            context = StandardTestDispatcher(scheduler = testScheduler),
            start = CoroutineStart.UNDISPATCHED,
        ) {
            vm.navigationCommands.collect { received += it }
        }

        // El primer envío despierta al colector suspendido y queda en el dispatcher hasta que ceda el test.
        nav.back(result = "primera")
        nav.back(result = "segunda")
        collector.cancelAndJoin()

        assertEquals(
            expected = emptyList(),
            actual = received,
        )
        assertEquals(
            expected = listOf("primera", "segunda").map {
                NavCommand.Back(
                    viewModel = "Model",
                    action = "volver",
                    result = it,
                )
            },
            actual = vm.navigationCommands.take(count = 2).toList(),
        )
        nav.back(result = "tercera")
        assertEquals(
            expected = NavCommand.Back(
                viewModel = "Model",
                action = "volver",
                result = "tercera",
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `rechaza rutas y resultados fuera del contrato de cada acción`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "cerrar",
            navigatesTo = setOf(element = Route::class),
            returnsResult = emptySet(),
        )
        val failures: List<Navigator.() -> Unit> = listOf(
            { navigate(route = OtherRoute) },
            { navigate(route = Route) { popUpTo<OtherRoute>() } },
            { backTo<OtherRoute>() },
            { replaceAll(route = OtherRoute) },
            { back(result = OtherRoute) },
        )
        failures.forEach { command ->
            val error = assertFailsWith<UndeclaredNavigationException> { nav.command() }
            assertContains(
                charSequence = error.message.orEmpty(),
                other = "Model.cerrar",
            )
            assertContains(
                charSequence = error.message.orEmpty(),
                other = "OtherRoute",
            )
        }
        nav.back()
        assertEquals(
            expected = NavCommand.Back(
                viewModel = "Model",
                action = "cerrar",
                result = null,
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `informa los incumplimientos como errores de la acción`() = runKoreTest {
        val vm = Model()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors += it }
        try {
            vm.bindKoreIntents {
                vm
                    .navigatorForAction(
                        viewModel = "Model",
                        action = "abrir",
                        navigatesTo = emptySet(),
                        returnsResult = emptySet(),
                    ).navigate(route = Route)
            }
            vm.execUiIntent(intent = Intent)
            vm.pendingWork.awaitIdle()
            val error = assertIs<UndeclaredNavigationException>(value = errors.single())
            assertContains(
                charSequence = error.message.orEmpty(),
                other = "Model.abrir",
            )
            assertContains(
                charSequence = error.message.orEmpty(),
                other = "navigatesTo",
            )
        } finally {
            UncaughtIntentErrors.uninstall()
        }
    }

    private object Route

    private object OtherRoute

    private object Intent : UiIntent

    private object State : UiState

    private class Model :
        KoreViewModel<State, Intent, UiEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { State },
        )
}
