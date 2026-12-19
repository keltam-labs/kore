package com.keltam.kore.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/** `ScreenPreview` sin ViewModel ni Koin, y `Stateful<VM>` con el ViewModel que crea Koin. */
@OptIn(ExperimentalTestApi::class)
class ScreenPreviewAndKoinTest {
    private val previous = KoreDispatchers.provider

    @BeforeTest fun setUp() {
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
        }
    }

    @AfterTest fun tearDown() {
        KoreDispatchers.provider = previous
        stopKoin()
    }

    @Test
    fun givenScreenPreview_whenScreenUsesStatefulOfViewModel_thenUsesPreviewStateSubstatesAndIntents() =
        runComposeUiTest {
            setContent {
                ScreenPreview(
                    uiState = CounterUiState(count = 7),
                    substates = { Confirm(text = "de la preview").enable() },
                    intents = { on<CounterUiIntent.Increment> { setUiState { copy(count = count + 1) } } },
                ) {
                    // Sin Koin: en una preview, Stateful<VM> no lo pide.
                    Stateful<CounterViewModel> {
                        val state by uiState()
                        OnInit { error(message = "OnInit no corre en una preview") }
                        Column {
                            Text(
                                text = "count=${state.count}",
                                modifier = Modifier.clickable { execUiIntent(intent = CounterUiIntent.Increment) },
                            )
                            UiSubstateIsEnabled<Confirm> { Text(text = "substate ${it.text}") }
                            Text(text = if (isPreview()) "preview" else "app")
                        }
                    }
                }
            }

            onNodeWithText(text = "substate de la preview").assertExists()
            onNodeWithText(text = "preview").assertExists()
            onNodeWithText(text = "count=7").performClick()
            onNodeWithText(text = "count=8").assertExists()
        }

    @Test
    fun givenKoinModule_whenStatefulOfViewModel_thenKoinCreatesItWithItsSavedStateHandle() = runComposeUiTest {
        startKoin {
            modules(modules = module { viewModel { CounterViewModel(savedStateHandle = get()) } })
        }
        setContent {
            Stateful<CounterViewModel> {
                val state by uiState()
                Text(
                    text = "count=${state.count}",
                    modifier = Modifier.clickable { execUiIntent(intent = CounterUiIntent.Increment) },
                )
            }
        }

        onNodeWithText(text = "count=0").performClick()
        onNodeWithText(text = "count=1").assertExists()
    }
}
