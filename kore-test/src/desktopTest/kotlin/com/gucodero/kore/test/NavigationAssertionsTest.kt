package com.gucodero.kore.test

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.navigation.backTo
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith

@OptIn(KoreInternalApi::class)
class NavigationAssertionsTest {
    @Test
    fun `comprueba cada orden en secuencia y señala las diferencias`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction("Model", "acción", setOf(String::class), setOf(Int::class))
        nav.navigate("notas")
        nav.back(2)
        nav.backTo<String>(inclusive = true)
        nav.replaceAll("inicio")

        val orders = collectNavigation(vm)
        assertFailure("No se esperaba navegación, pero llegó Navigate") { orders.assertNoNavigation() }
        assertFailure("Se esperaba Navigate(otra), pero llegó Navigate") { orders.assertNavigated("otra") }
        orders.assertNavigated("notas")
        assertFailure("Se esperaba Back(3), pero llegó Back") { orders.assertBack(3) }
        orders.assertBack(2)
        assertFailure("Se esperaba BackTo(String, inclusive=false), pero llegó BackTo") { orders.assertBackTo<String>() }
        orders.assertBackTo<String>(inclusive = true)
        assertFailure("Se esperaba ReplaceAll(otra), pero llegó ReplaceAll") { orders.assertReplacedAll("otra") }
        orders.assertReplacedAll("inicio")
        orders.assertNoNavigation()
        assertFailure("Se esperaba Back(null), pero no llegó ninguna orden") { orders.assertBack() }
    }

    private fun assertFailure(message: String, assertion: () -> Unit) {
        assertContains(assertFailsWith<AssertionError> { assertion() }.message.orEmpty(), message)
    }

    private object State : UiState
    private class Model : KoreViewModel<State, UiIntent, UiEffect>(SavedStateHandle(), { State })
}
