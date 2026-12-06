package com.gucodero.kore.fixtures.app

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.fixtures.notes.NotesUiIntent
import com.gucodero.kore.fixtures.notes.NotesViewModel
import com.gucodero.kore.test.awaitIdle
import com.gucodero.kore.test.runKoreTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.koin.core.Koin
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * El registro que genera Kore, en cada target: Koin crea los ViewModels de la app y de la feature con sus
 * dependencias, y cada intent llega a su `@Action` por el despacho generado.
 */
class WiringTest {

    private fun koin(): Koin = koinApplication {
        // En la app, el SavedStateHandle lo da la pantalla al crear el ViewModel; aquí, uno vacío.
        modules(AppKore().koinModules + appModule + module { factory { SavedStateHandle() } })
    }.koin

    @Test
    fun givenAppKoinModules_whenAppViewModelReceivesIntent_thenItsActionRuns() = runKoreTest {
        val viewModel = koin().get<HomeViewModel>()

        viewModel.execUiIntent(HomeUiIntent.Visit)
        viewModel.execUiIntent(HomeUiIntent.Visit)
        awaitIdle(viewModel)

        assertEquals(2, viewModel.uiState.visits)
    }

    @Test
    fun givenAppKoinModules_whenFeatureViewModelReceivesIntents_thenEachReachesItsActionWithItsDependencies() = runKoreTest {
        val viewModel = koin().get<NotesViewModel>()

        viewModel.execUiIntent(NotesUiIntent.Add(" first "))
        viewModel.execUiIntent(NotesUiIntent.Add("second"))
        awaitIdle(viewModel)
        assertEquals(listOf("FIRST", "SECOND"), viewModel.uiState.notes)

        viewModel.execUiIntent(NotesUiIntent.Clear)
        awaitIdle(viewModel)
        assertEquals(emptyList(), viewModel.uiState.notes)
    }
}
