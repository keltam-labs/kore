package com.keltam.kore.sample.notes

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.keltam.kore.ResourceState
import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.domain.NotesRepository
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class NotesScreenTest {
    @AfterTest
    fun cerrarKoin() {
        stopKoin()
    }

    @Test
    fun `Dada una lista vacia cuando se agrega una nota entonces aparece en pantalla`() = runComposeUiTest {
        val repository = mock<NotesRepository>()
        val note = buildNote(text = "Regar")
        everySuspend { repository.notes() } returns Output.Success(data = emptyList())
        everySuspend { repository.add(text = note.text) } returns Output.Success(data = note)
        val vm = notesViewModel(repository = repository)
        startKoin { modules(modules = module { viewModel { vm } }) }
        setContent {
            NotesScreen()
        }
        waitUntil(timeoutMillis = 5_000) { vm.uiState.notes is ResourceState.Success }
        onNodeWithText(text = "No hay notas").assertIsDisplayed()

        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = note.text)
        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft == note.text }
        onNodeWithTag(testTag = NotesTags.ADD).performClick()

        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft.isEmpty() }
        onNodeWithText(text = note.text).assertIsDisplayed()
        verifySuspend { repository.add(text = note.text) }
    }
}
