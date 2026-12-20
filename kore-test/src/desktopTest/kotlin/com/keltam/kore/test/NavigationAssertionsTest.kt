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
    fun `checks each command in order and reports mismatches`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "action",
            navigatesTo = setOf(element = String::class),
            returnsResult = setOf(element = Int::class),
        )
        nav.navigate(route = "notes")
        nav.back(result = 2)
        nav.backTo<String>(inclusive = true)
        nav.replaceAll(route = "start")

        val orders = collectNavigation(viewModel = vm)
        assertFailure(message = "Expected no navigation but received Navigate") { orders.assertNoNavigation() }
        assertFailure(
            message = "Expected Navigate(other) but received Navigate",
        ) { orders.assertNavigated(route = "other") }
        orders.assertNavigated(route = "notes")
        assertFailure(message = "Expected Back(3) but received Back") { orders.assertBack(result = 3) }
        orders.assertBack(result = 2)
        assertFailure(
            message = "Expected BackTo(String, inclusive=false) but received BackTo",
        ) { orders.assertBackTo<String>() }
        orders.assertBackTo<String>(inclusive = true)
        assertFailure(
            message = "Expected ReplaceAll(other) but received ReplaceAll",
        ) { orders.assertReplacedAll(route = "other") }
        orders.assertReplacedAll(route = "start")
        orders.assertNoNavigation()
        assertFailure(message = "Expected Back(null) but received no command") { orders.assertBack() }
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
