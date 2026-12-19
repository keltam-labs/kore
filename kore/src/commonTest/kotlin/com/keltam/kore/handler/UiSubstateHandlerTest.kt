package com.keltam.kore.handler

import com.keltam.kore.UiSubstate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class UiSubstateHandlerTest {
    private data class Dialog(
        val message: String,
    ) : UiSubstate

    private data object Panel : UiSubstate

    @Test
    fun givenEnabledSubstates_whenAllDisabled_thenDisabledWithoutValue() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(value = Dialog(message = "Hola"))
        handler.enableUiSubstate(value = Panel)

        handler.disableAllUiSubstates()

        assertFalse(actual = handler.isUiSubstateEnabled<Dialog>())
        assertFalse(actual = handler.isUiSubstateEnabled<Panel>())
        assertNull(actual = handler.getUiSubstate<Dialog>())
        assertNull(actual = handler.getUiSubstate<Panel>())
    }

    @Test
    fun givenDisabledSubstates_whenOneEnabled_thenReadsItsValue() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(value = Dialog(message = "Hola"))
        handler.disableAllUiSubstates()

        handler.enableUiSubstate(value = Dialog(message = "Otra vez"))

        assertEquals(
            expected = Dialog(message = "Otra vez"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }

    @Test
    fun givenTimedSubstate_whenTimePasses_thenDisabled() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()

        advanceTimeBy(delayTimeMillis = 3_001)

        assertFalse(actual = handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenTimeHasNotPassed_thenStillEnabledWithItsValue() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()

        advanceTimeBy(delayTimeMillis = 2_000)

        assertEquals(
            expected = Dialog(message = "Guardado"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }

    @Test
    fun givenHandlerWithOwner_whenTimedSubstateEnabled_thenTimerRunsInOwnerScope() = runTest {
        val ownerJob = Job()
        val handler = uiSubstateHandler(
            coroutineScope = CoroutineScope(
                context =
                    StandardTestDispatcher(scheduler = testScheduler) + ownerJob,
            ),
        )

        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()

        assertEquals(
            expected = 1,
            actual = ownerJob.children.count(),
        )
    }

    @Test
    fun givenTimedSubstate_whenOwnerScopeCancelled_thenTimerDiesAndNoLongerDisablesIt() = runTest {
        val ownerJob = Job()
        val owner = CoroutineScope(context = StandardTestDispatcher(scheduler = testScheduler) + ownerJob)
        val handler = uiSubstateHandler(coroutineScope = owner)
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()

        owner.cancel()
        advanceTimeBy(delayTimeMillis = 5_000)
        runCurrent()

        assertTrue(actual = ownerJob.children.none())
        assertTrue(actual = handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstateClosedByHand_whenAnotherEnabledWithoutTime_thenOldTimerDoesNotCloseIt() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_000)
        handler.disableUiSubstate<Dialog>()
        advanceTimeBy(delayTimeMillis = 1_000)

        handler.enableUiSubstate(value = Dialog(message = "Error"))
        advanceTimeBy(delayTimeMillis = 5_000)

        assertEquals(
            expected = Dialog(message = "Error"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }

    @Test
    fun givenTimedSubstate_whenEnabledWithTimeAgain_thenShowsNewValueAndRestartsTheTimer() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(
            value = Dialog(message = "Primero"),
            duration = 3.seconds,
        )
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_000)

        handler.enableUiSubstate(
            value = Dialog(message = "Segundo"),
            duration = 3.seconds,
        )
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_000)

        assertEquals(
            expected = Dialog(message = "Segundo"),
            actual = handler.getUiSubstate<Dialog>(),
        )
        advanceTimeBy(delayTimeMillis = 1_001)
        assertFalse(actual = handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenSubstateEnabledWithoutTime_whenEnabledWithTime_thenShowsNewValueAndClosesWhenTimePasses() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(value = Dialog(message = "Primero"))

        handler.enableUiSubstate(
            value = Dialog(message = "Segundo"),
            duration = 3.seconds,
        )
        runCurrent()

        assertEquals(
            expected = Dialog(message = "Segundo"),
            actual = handler.getUiSubstate<Dialog>(),
        )
        advanceTimeBy(delayTimeMillis = 3_001)
        assertFalse(actual = handler.isUiSubstateEnabled<Dialog>())
    }

    @Test
    fun givenTimedSubstate_whenReplaced_thenOldTimerDoesNotCloseIt() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        runCurrent()

        handler.replaceUiSubstate(value = Dialog(message = "Editando"))
        advanceTimeBy(delayTimeMillis = 5_000)

        assertEquals(
            expected = Dialog(message = "Editando"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }

    @Test
    fun givenTimedSubstates_whenAllDisabled_thenTimersAreCancelled() = runTest {
        val ownerJob = Job()
        val handler = uiSubstateHandler(
            coroutineScope = CoroutineScope(
                context =
                    StandardTestDispatcher(scheduler = testScheduler) + ownerJob,
            ),
        )
        handler.enableUiSubstate(
            value = Dialog(message = "Guardado"),
            duration = 3.seconds,
        )
        handler.enableUiSubstate(
            value = Panel,
            duration = 3.seconds,
        )
        runCurrent()

        handler.disableAllUiSubstates()
        runCurrent()

        assertTrue(actual = ownerJob.children.none())
        assertFalse(actual = handler.isUiSubstateEnabled<Dialog>())
        assertFalse(actual = handler.isUiSubstateEnabled<Panel>())
    }

    @Test
    fun givenEnabledSubstate_whenEnabledWithAnotherValue_thenKeepsTheFirst() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(value = Dialog(message = "Primero"))

        handler.enableUiSubstate(value = Dialog(message = "Segundo"))

        assertEquals(
            expected = Dialog(message = "Primero"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }

    @Test
    fun givenEnabledSubstate_whenReplaced_thenTakesNewValueWithoutBeingDisabled() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        handler.enableUiSubstate(value = Dialog(message = "Catálogo"))
        val seen = mutableListOf<Dialog?>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.observeUiSubstate(kClass = Dialog::class).collect { value -> seen.add(element = value) }
        }

        handler.replaceUiSubstate(value = Dialog(message = "Configuración"))

        assertEquals(
            expected = Dialog(message = "Configuración"),
            actual = handler.getUiSubstate<Dialog>(),
        )
        assertEquals<List<Dialog?>>(
            expected = listOf(Dialog(message = "Catálogo"), Dialog(message = "Configuración")),
            actual = seen,
        )
    }

    @Test
    fun givenObservedSubstate_whenEnabledAndDisabled_thenFlowValueFollowsWithoutCollecting() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)
        val dialog = handler.observeUiSubstate<Dialog>()
        assertNull(actual = dialog.value)

        handler.enableUiSubstate(value = Dialog(message = "Hola"))
        assertEquals(
            expected = Dialog(message = "Hola"),
            actual = dialog.value,
        )

        handler.disableUiSubstate<Dialog>()
        assertNull(actual = dialog.value)
        assertFalse(actual = dialog is MutableStateFlow<*>)
    }

    @Test
    fun givenDisabledSubstate_whenReplaced_thenEnabledWithThatValue() = runTest {
        val handler = uiSubstateHandler(coroutineScope = backgroundScope)

        handler.replaceUiSubstate(value = Dialog(message = "Hola"))

        assertEquals(
            expected = Dialog(message = "Hola"),
            actual = handler.getUiSubstate<Dialog>(),
        )
    }
}
