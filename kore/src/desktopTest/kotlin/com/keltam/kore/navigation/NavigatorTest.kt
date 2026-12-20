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
    fun `retains all commands before the first collector and delivers each once`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "open",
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
        nav.back(result = "saved")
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
                        action = "open",
                        route = Route,
                        options = options,
                    )
                } + listOf(
                    NavCommand.Back(
                        viewModel = "Model",
                        action = "open",
                        result = "saved",
                    ),
                    NavCommand.BackTo(
                        viewModel = "Model",
                        action = "open",
                        route = Route::class,
                        inclusive = true,
                    ),
                    NavCommand.ReplaceAll(
                        viewModel = "Model",
                        action = "open",
                        route = Route,
                    ),
                ),
            actual = vm.navigationCommands.take(count = 68).toList(),
        )
        vm
            .navigatorForAction(
                viewModel = "Model",
                action = "back",
                navigatesTo = emptySet(),
                returnsResult = emptySet(),
            ).back()
        assertEquals(
            expected = NavCommand.Back(
                viewModel = "Model",
                action = "back",
                result = null,
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `after cancellation between commands the next collector receives only the pending command`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "back",
            navigatesTo = emptySet(),
            returnsResult = setOf(element = String::class),
        )
        nav.back(result = "first")
        nav.back(result = "second")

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
                    action = "back",
                    result = "first",
                ),
            ),
            actual = received,
        )
        nav.back(result = "third")
        assertEquals(
            expected = listOf("second", "third").map {
                NavCommand.Back(
                    viewModel = "Model",
                    action = "back",
                    result = it,
                )
            },
            actual = vm.navigationCommands.take(count = 2).toList(),
        )
    }

    @Test
    fun `cancellation on receipt preserves the head of the queue for the next collector`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "back",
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

        // The first send wakes the suspended collector, which stays queued on the dispatcher until the test yields.
        nav.back(result = "first")
        nav.back(result = "second")
        collector.cancelAndJoin()

        assertEquals(
            expected = emptyList(),
            actual = received,
        )
        assertEquals(
            expected = listOf("first", "second").map {
                NavCommand.Back(
                    viewModel = "Model",
                    action = "back",
                    result = it,
                )
            },
            actual = vm.navigationCommands.take(count = 2).toList(),
        )
        nav.back(result = "third")
        assertEquals(
            expected = NavCommand.Back(
                viewModel = "Model",
                action = "back",
                result = "third",
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `rejects routes and results outside each action contract`() = runKoreTest {
        val vm = Model()
        val nav = vm.navigatorForAction(
            viewModel = "Model",
            action = "close",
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
                other = "Model.close",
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
                action = "close",
                result = null,
            ),
            actual = vm.navigationCommands.first(),
        )
    }

    @Test
    fun `reports violations as action errors`() = runKoreTest {
        val vm = Model()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors += it }
        try {
            vm.bindKoreIntents {
                vm
                    .navigatorForAction(
                        viewModel = "Model",
                        action = "open",
                        navigatesTo = emptySet(),
                        returnsResult = emptySet(),
                    ).navigate(route = Route)
            }
            vm.execUiIntent(intent = Intent)
            vm.pendingWork.awaitIdle()
            val error = assertIs<UndeclaredNavigationException>(value = errors.single())
            assertContains(
                charSequence = error.message.orEmpty(),
                other = "Model.open",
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
