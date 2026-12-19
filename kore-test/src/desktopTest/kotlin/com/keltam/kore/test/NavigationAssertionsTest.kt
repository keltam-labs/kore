package com.keltam.kore.test

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.navigation.backTo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

@OptIn(KoreInternalApi::class)
class NavigationAssertionsTest {
    @Test
    fun `comprueba cada orden en secuencia y señala las diferencias`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "acción",
            navigatesTo = setOf(element = String::class),
            returnsResult = setOf(element = Int::class),
        )
        nav.navigate(route = "notas")
        nav.back(result = 2)
        nav.backTo<String>(inclusive = true)
        nav.replaceAll(route = "inicio")

        val orders = collectNavigation(viewModel = vm)
        assertFailure(message = "No se esperaba navegación, pero llegó Navigate") { orders.assertNoNavigation() }
        assertFailure(
            message = "Se esperaba Navigate(otra), pero llegó Navigate",
        ) { orders.assertNavigated(route = "otra") }
        orders.assertNavigated(route = "notas")
        assertFailure(message = "Se esperaba Back(3), pero llegó Back") { orders.assertBack(result = 3) }
        orders.assertBack(result = 2)
        assertFailure(
            message = "Se esperaba BackTo(String, inclusive=false), pero llegó BackTo",
        ) { orders.assertBackTo<String>() }
        orders.assertBackTo<String>(inclusive = true)
        assertFailure(
            message = "Se esperaba ReplaceAll(otra), pero llegó ReplaceAll",
        ) { orders.assertReplacedAll(route = "otra") }
        orders.assertReplacedAll(route = "inicio")
        orders.assertNoNavigation()
        assertFailure(message = "Se esperaba Back(null), pero no llegó ninguna orden") { orders.assertBack() }
    }

    private fun assertFailure(
        message: String,
        assertion: () -> Unit,
    ) {
        assertContains(
            charSequence = assertFailsWith<AssertionError> { assertion() }.message.orEmpty(),
            other = message,
        )
    }

    private object State : UiState

    private class Model :
        KoreViewModel<State, UiIntent, UiEffect>(
            savedStateHandle = SavedStateHandle(),
            defaultUiState = { State },
        )
}
