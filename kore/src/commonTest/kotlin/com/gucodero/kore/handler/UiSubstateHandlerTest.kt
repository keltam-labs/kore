package com.gucodero.kore.handler

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UiSubstateHandlerTest {

    private data class Dialog(val message: String) : UiSubstate
    private data object Panel : UiSubstate

    @Test
    fun givenEnabledSubstates_whenAllDeactivated_thenDisabledWithoutValue() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Hola"))
        handler.enableUiSubstate(Panel)

        handler.deactivateAllUiSubstates()

        assertFalse(handler.isUiSubstateEnabled<Dialog>())
        assertFalse(handler.isUiSubstateEnabled<Panel>())
        assertNull(handler.getUiSubstate<Dialog>())
        assertNull(handler.getUiSubstate<Panel>())
    }

    @Test
    fun givenDeactivatedSubstates_whenOneEnabled_thenReadsItsValue() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Hola"))
        handler.deactivateAllUiSubstates()

        handler.enableUiSubstate(Dialog(message = "Otra vez"))

        assertEquals(Dialog(message = "Otra vez"), handler.getUiSubstate<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenTimePasses_thenDisabled() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()

        advanceTimeBy(3_001)

        assertFalse(handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenTimeHasNotPassed_thenStillEnabledWithItsValue() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()

        advanceTimeBy(2_000)

        assertEquals(Dialog(message = "Guardado"), handler.getUiSubstate<Dialog>())
    }

    @Test
    fun givenHandlerWithOwner_whenTimedSubstateEnabled_thenTimerRunsInOwnerScope() = runTest {
        val ownerJob = Job()
        val handler = uiSubstateHandler(CoroutineScope(StandardTestDispatcher(testScheduler) + ownerJob))

        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()

        assertEquals(1, ownerJob.children.count())
    }

    @Test
    fun givenTimedSubstate_whenOwnerScopeCancelled_thenTimerDiesAndNoLongerDisablesIt() = runTest {
        val ownerJob = Job()
        val owner = CoroutineScope(StandardTestDispatcher(testScheduler) + ownerJob)
        val handler = uiSubstateHandler(owner)
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()

        owner.cancel()
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(ownerJob.children.none())
        assertTrue(handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstateClosedByHand_whenAnotherEnabledWithoutTime_thenOldTimerDoesNotCloseIt() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()
        advanceTimeBy(1_000)
        handler.disableUiSubstate<Dialog>()
        advanceTimeBy(1_000)

        handler.enableUiSubstate(Dialog(message = "Error"))
        advanceTimeBy(5_000)

        assertEquals(Dialog(message = "Error"), handler.getUiSubstate<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenEnabledWithTimeAgain_thenShowsNewValueAndRestartsTheTimer() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Primero"), timeMillis = 3_000)
        runCurrent()
        advanceTimeBy(2_000)

        handler.enableUiSubstate(Dialog(message = "Segundo"), timeMillis = 3_000)
        runCurrent()
        advanceTimeBy(2_000)

        assertEquals(Dialog(message = "Segundo"), handler.getUiSubstate<Dialog>())
        advanceTimeBy(1_001)
        assertFalse(handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenSubstateEnabledWithoutTime_whenEnabledWithTime_thenShowsNewValueAndClosesWhenTimePasses() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Primero"))

        handler.enableUiSubstate(Dialog(message = "Segundo"), timeMillis = 3_000)
        runCurrent()

        assertEquals(Dialog(message = "Segundo"), handler.getUiSubstate<Dialog>())
        advanceTimeBy(3_001)
        assertFalse(handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenReplaced_thenOldTimerDoesNotCloseIt() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        runCurrent()

        handler.replaceUiSubstate(Dialog(message = "Editando"))
        advanceTimeBy(5_000)

        assertEquals(Dialog(message = "Editando"), handler.getUiSubstate<Dialog>())
    }

    @Test
    fun givenTimedSubstates_whenAllDeactivated_thenTimersAreCancelled() = runTest {
        val ownerJob = Job()
        val handler = uiSubstateHandler(CoroutineScope(StandardTestDispatcher(testScheduler) + ownerJob))
        handler.enableUiSubstate(Dialog(message = "Guardado"), timeMillis = 3_000)
        handler.enableUiSubstate(Panel, timeMillis = 3_000)
        runCurrent()

        handler.deactivateAllUiSubstates()
        runCurrent()

        assertTrue(ownerJob.children.none())
        assertFalse(handler.isUiSubstateEnabled<Dialog>())
        assertFalse(handler.isUiSubstateEnabled<Panel>())
    }

    @Test
    fun givenEnabledSubstate_whenEnabledWithAnotherValue_thenKeepsTheFirst() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Primero"))

        handler.enableUiSubstate(Dialog(message = "Segundo"))

        assertEquals(Dialog(message = "Primero"), handler.getUiSubstate<Dialog>())
    }

    @Test
    fun givenEnabledSubstate_whenReplaced_thenTakesNewValueWithoutBeingDisabled() = runTest {
        val handler = uiSubstateHandler(backgroundScope)
        handler.enableUiSubstate(Dialog(message = "Catálogo"))
        val seen = mutableListOf<Dialog?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            handler.registerUiSubstate(Dialog::class).collect { value -> seen.add(value) }
        }

        handler.replaceUiSubstate(Dialog(message = "Configuración"))

        assertEquals(Dialog(message = "Configuración"), handler.getUiSubstate<Dialog>())
        assertEquals<List<Dialog?>>(listOf(Dialog(message = "Catálogo"), Dialog(message = "Configuración")), seen)
    }

    @Test
    fun givenDisabledSubstate_whenReplaced_thenEnabledWithThatValue() = runTest {
        val handler = uiSubstateHandler(backgroundScope)

        handler.replaceUiSubstate(Dialog(message = "Hola"))

        assertEquals(Dialog(message = "Hola"), handler.getUiSubstate<Dialog>())
    }
}
