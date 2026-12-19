package com.keltam.kore.output

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class OutputTest {
    private sealed interface NotesError {
        data class Missing(
            val id: Int,
        ) : NotesError

        data object Offline : NotesError
    }

    private val success: Output<String, NotesError> = Output.Success("nota")
    private val failure: Output<String, NotesError> = Output.Failure(NotesError.Missing(7))

    @Test
    fun givenSuccess_whenCheckingVariants_thenContractExposesData() {
        if (success.isSuccess()) {
            assertEquals("nota", success.data)
        } else {
            fail("Se esperaba un éxito")
        }
        assertFalse(success.isFailure())
    }

    @Test
    fun givenFailure_whenCheckingVariants_thenContractExposesError() {
        if (failure.isFailure()) {
            assertEquals(NotesError.Missing(7), failure.error)
        } else {
            fail("Se esperaba un fallo")
        }
        assertFalse(failure.isSuccess())
    }

    @Test
    fun givenBothVariants_whenChainingActions_thenOnlyMatchingActionRuns() {
        assertSame(
            success,
            success
                .onSuccess { assertEquals("nota", it) }
                .onFailure { fail("Se ejecutó la acción de fallo") },
        )
        assertSame(
            failure,
            failure
                .onSuccess { fail("Se ejecutó la acción de éxito") }
                .onFailure { assertEquals(NotesError.Missing(7), it) },
        )
        assertSame(failure, failure.onFailure { })
    }

    @Test
    fun givenSealedErrors_whenFilteringFailure_thenOnlyMatchingSubtypeRuns() {
        var receivedId: Int? = null
        val chained: Output<String, NotesError> = failure.onFailure(NotesError.Missing::class) { receivedId = it.id }
        assertSame(failure, chained)
        assertEquals(7, receivedId)
        assertSame(failure, failure.onFailure(NotesError.Offline::class) { fail("Subtipo inesperado") })
        assertSame(success, success.onFailure(NotesError.Missing::class) { fail("Se esperaba un éxito") })
    }

    @Test
    fun givenBothVariants_whenMappingData_thenOnlySuccessChanges() {
        assertEquals(Output.Success(4), success.map { it.length })
        assertSame(failure, failure.map { fail("Se transformó un fallo") })
    }

    @Test
    fun givenBothVariants_whenMappingError_thenOnlyFailureChanges() {
        assertSame(success, success.mapFailure { fail("Se transformó un éxito") })
        assertEquals(Output.Failure("sin nota"), failure.mapFailure { "sin nota" })
    }

    @Test
    fun givenListResults_whenMappingEachItem_thenOnlySuccessItemsChange() {
        val notes: Output<List<String>, NotesError> = Output.Success(listOf("a", "nota"))
        val empty: Output<List<String>, NotesError> = Output.Success(emptyList())
        val failed: Output<List<String>, NotesError> = Output.Failure(NotesError.Offline)
        assertEquals(Output.Success(listOf(1, 4)), notes.mapEach { it.length })
        val mappedEmpty: Output<List<Int>, NotesError> = empty.mapEach { fail("Se transformó una lista vacía") }
        assertEquals(Output.Success(emptyList()), mappedEmpty)
        assertSame(failed, failed.mapEach { fail("Se transformó un fallo") })
    }

    @Test
    fun givenBothVariants_whenFlatMapping_thenSuccessUsesNextResultAndFailureShortCircuits() {
        val next: Output<Int, NotesError> = Output.Failure(NotesError.Offline)
        assertEquals(Output.Success(4), success.flatMap { Output.Success(it.length) })
        assertSame(next, success.flatMap { next })
        assertSame(failure, failure.flatMap { fail("Se continuó tras un fallo") })
    }

    @Test
    fun givenBothVariants_whenFolding_thenOnlyMatchingBranchRuns() {
        assertEquals(
            4,
            success.fold(
                onSuccess = { it.length },
                onFailure = { fail("Se plegó como fallo") },
            ),
        )
        assertEquals(
            NotesError.Missing(7),
            failure.fold(
                onSuccess = { fail("Se plegó como éxito") },
                onFailure = { it },
            ),
        )
    }

    @Test
    fun givenBothVariants_whenAccessingNullableValues_thenOnlyPresentValueIsReturned() {
        assertEquals("nota", success.getOrNull())
        assertNull(success.errorOrNull())
        assertNull(failure.getOrNull())
        assertEquals(NotesError.Missing(7), failure.errorOrNull())
    }

    @Test
    fun givenBothVariants_whenConvertingToUnit_thenOnlySuccessDiscardsItsData() {
        assertEquals(Output.Success(Unit), success.toUnit())
        assertSame<Output<*, NotesError>>(failure, failure.toUnit())
    }

    @Test
    fun givenFailureWithoutData_whenWideningOutput_thenErrorIsPreserved() {
        val narrow: Output<Nothing, NotesError.Missing> = Output.Failure(NotesError.Missing(7))
        val wide: Output<String, NotesError> = narrow
        assertSame(narrow, wide)
        assertTrue(wide.isFailure())
    }
}
