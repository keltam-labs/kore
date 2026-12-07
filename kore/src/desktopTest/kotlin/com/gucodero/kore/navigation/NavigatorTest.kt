package com.gucodero.kore.navigation

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UncaughtIntentErrors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import com.gucodero.kore.test.runKoreTest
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
