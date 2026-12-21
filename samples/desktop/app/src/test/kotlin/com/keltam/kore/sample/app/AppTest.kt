package com.keltam.kore.sample.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.driver.KoreDriverDispatchResult
import com.keltam.kore.driver.KoreDriverScreen
import com.keltam.kore.driver.KoreDriverState
import com.keltam.kore.sample.about.AboutTags
import com.keltam.kore.sample.about.AboutViewModel
import com.keltam.kore.sample.about.ServerInfoTags
import com.keltam.kore.sample.notes.NotesTags
import com.keltam.kore.sample.notes.NotesViewModel
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.NotesRepository
import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.koin.core.parameter.parametersOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * Runs the app with Kore's generated Koin registrations, a fake server with configurable latency and both
 * screens. The ViewModels run on the real main thread, so each step waits for the UI to show the result.
 */
@OptIn(ExperimentalTestApi::class)
class AppTest {
    @AfterTest
    fun tearDown() = stopApp()

    @Test
    fun givenDiscoveredRegistries_whenStartingApp_thenLoadsFeaturesAndNetwork() = runComposeUiTest {
        val koin = startApp()
        runOnUiThread {
            assertNotNull(actual = koin.getOrNull<HttpClient>())
            assertNotNull(actual = koin.getOrNull<NotesRepository>())
            assertNotNull(actual = koin.getOrNull<AddNoteUC>())

            // Compose supplies this parameter when creating a ViewModel. Here we request it directly.
            koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
            koin.get<AboutViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
        }
    }

    @Test
    fun givenNotesScreen_whenQueriedAndOperatedThroughDriver_thenExposesIntentsAndAddsNote() = runComposeUiTest {
        val koin = startApp()
        setContent { App() }
        awaitText(text = "Buy bread")

        val driver = koin.get<KoreDriver>()
        val screen = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single())
        assertEquals(
            expected = "com.keltam.kore.navigation.MainHost",
            actual = screen.host.serialName,
        )
        val state = assertIs<KoreDriverState.Encoded>(value = screen.state)
        val notes = state.value.jsonObject
            .getValue(key = "notes")
            .jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "success"),
            actual = notes["variant"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "Buy bread"),
            actual = notes
                .getValue(key = "data")
                .jsonArray
                .first()
                .jsonObject["text"],
        )
        assertNotNull(actual = state.shape)
        assertTrue(actual = screen.intents.any { it.type == "update-draft" })
        val edit = driver.dispatch(
            type = "update-draft",
            json = """{"text":"Note via driver"}""",
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = edit)
        assertNull(actual = edit.error)
        awaitText(text = "Note via driver")
        val added = driver
            .call(
                name = "kore_dispatch",
                arguments = Json.parseToJsonElement(
                    string = """{"type":"com.keltam.kore.sample.notes.NotesUiIntent.Add","json":{"text":"Note via driver"},"screen":${JsonPrimitive(
                        value = screen.screen,
                    )}}""",
                ),
            ).jsonObject
        assertNull(actual = added["error"])
        val index = notes.getValue(key = "data").jsonArray.size
        assertEquals(
            expected = """[{"type":"ScrollToNote","content":{"index":$index}}]""",
            actual = added.getValue(key = "effects").toString(),
        )
        awaitText(text = "Note added: Note via driver")
    }

    @Test
    fun givenNotesAndAbout_whenNavigatingBetweenScreens_thenPreservesBothFlows() = runComposeUiTest {
        startApp()
        setContent { App() }

        // OnInit dispatches the initialization intent and the server returns the list.
        awaitText(text = "Buy bread")
        awaitText(text = "Pay the power bill")

        // The new note appears and a snackbar confirms the addition.
        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "Water the plants")
        onNodeWithTag(testTag = NotesTags.ADD).performClick()
        awaitText(text = "Note added: Water the plants")
        awaitText(text = "Water the plants")

        // The global dialog shows the duplicate warning from the use case.
        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "  buy bread  ")
        onNodeWithTag(testTag = NotesTags.ADD).performClick()
        awaitText(text = "A note already says “buy bread”")
        onNodeWithTag(testTag = AppTags.DISMISS).performClick()
        awaitGone(text = "A note already says “buy bread”")

        // Deleting a note requires confirmation in a dialog.
        onNodeWithTag(testTag = NotesTags.delete(id = 1)).performClick()
        awaitText(text = "Delete this note?")
        onNodeWithTag(testTag = NotesTags.CONFIRM).performClick()
        awaitGone(text = "Delete this note?")
        awaitGone(text = "Buy bread")

        // The Navigator opens About. Resetting the list notifies the Notes screen.
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Test server · 3 notes")
        onNodeWithTag(testTag = AboutTags.RESET).performClick()
        awaitText(text = "Notes reset")
        onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Buy bread")
        awaitGone(text = "Water the plants")
    }

    @Test
    fun givenPendingReset_whenReturningToNotesBeforeCompletion_thenUpdatesNotes() = runComposeUiTest {
        val resetRequested = CompletableDeferred<Unit>()
        val allowReset = CompletableDeferred<Unit>()
        val server = FakeServer(latency = Duration.ZERO) {
            resetRequested.complete(value = Unit)
            allowReset.await()
        }
        startApp(server = server)
        try {
            setContent { App() }
            awaitText(text = "Buy bread")
            onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "Water the plants")
            onNodeWithTag(testTag = NotesTags.ADD).performClick()
            awaitText(text = "Water the plants")

            onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
            awaitText(text = "Test server · 4 notes")
            onNodeWithTag(testTag = AboutTags.RESET).performClick()
            waitUntil(timeoutMillis = 5_000) { resetRequested.isCompleted }
            onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
            awaitGone(text = "Reset notes")
            awaitText(text = "Water the plants")

            allowReset.complete(value = Unit)
            awaitGone(text = "Water the plants")
            awaitText(text = "Buy bread")
        } finally {
            allowReset.complete(value = Unit)
        }
    }

    @Test
    fun givenSidebar_whenSwitchingSections_thenRestoresEachSubpage() = runComposeUiTest {
        startApp()
        setContent { App() }

        onNodeWithTag(testTag = NotesTags.HELP).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Notes help")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithTag(testTag = AboutTags.DETAILS).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Sample server")

        onNodeWithTag(testTag = AppTags.HOME).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Notes help")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Sample server")
        onNodeWithTag(testTag = ServerInfoTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Server details")
        onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Help")
    }

    @Test
    fun givenAboutDetail_whenMarkingAsRead_thenReturnsResultToAbout() = runComposeUiTest {
        startApp()
        setContent { App() }
        awaitText(text = "About")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Server details")
        onNodeWithTag(testTag = AboutTags.DETAILS).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Mark as read")
        onNodeWithTag(testTag = ServerInfoTags.CONFIRM).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Server details marked as read")
    }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = text).fetchSemanticsNodes().isEmpty() }
}
