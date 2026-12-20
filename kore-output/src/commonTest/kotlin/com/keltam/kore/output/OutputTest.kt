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

    private val success: Output<String, NotesError> = Output.Success(data = "note")
    private val failure: Output<String, NotesError> = Output.Failure(error = NotesError.Missing(id = 7))

    @Test
    fun givenSuccess_whenCheckingVariants_thenContractExposesData() {
        if (success.isSuccess()) {
            assertEquals(
                expected = "note",
                actual = success.data,
            )
        } else {
            fail(message = "Expected a success")
        }
        assertFalse(actual = success.isFailure())
    }

    @Test
    fun givenFailure_whenCheckingVariants_thenContractExposesError() {
        if (failure.isFailure()) {
            assertEquals(
                expected = NotesError.Missing(id = 7),
                actual = failure.error,
            )
        } else {
            fail(message = "Expected a failure")
        }
        assertFalse(actual = failure.isSuccess())
    }

    @Test
    fun givenBothVariants_whenChainingActions_thenOnlyMatchingActionRuns() {
        assertSame(
            expected = success,
            actual = success
                .onSuccess {
                    assertEquals(
                        expected = "note",
                        actual = it,
                    )
                }.onFailure { fail(message = "Failure action ran") },
        )
        assertSame(
            expected = failure,
            actual = failure
                .onSuccess { fail(message = "Success action ran") }
                .onFailure {
                    assertEquals(
                        expected = NotesError.Missing(id = 7),
                        actual = it,
                    )
                },
        )
        assertSame(
            expected = failure,
            actual = failure.onFailure { },
        )
    }

    @Test
    fun givenSealedErrors_whenFilteringFailure_thenOnlyMatchingSubtypeRuns() {
        var receivedId: Int? = null
        val chained: Output<String, NotesError> = failure.onFailure(type = NotesError.Missing::class) {
            receivedId = it.id
        }
        assertSame(
            expected = failure,
            actual = chained,
        )
        assertEquals(
            expected = 7,
            actual = receivedId,
        )
        assertSame(
            expected = failure,
            actual = failure.onFailure(type = NotesError.Offline::class) { fail(message = "Unexpected subtype") },
        )
        assertSame(
            expected = success,
            actual = success.onFailure(type = NotesError.Missing::class) { fail(message = "Expected a success") },
        )
    }

    @Test
    fun givenBothVariants_whenMappingData_thenOnlySuccessChanges() {
        assertEquals(
            expected = Output.Success(data = 4),
            actual = success.map { it.length },
        )
        assertSame(
            expected = failure,
            actual = failure.map { fail(message = "Transformed a failure") },
        )
    }

    @Test
    fun givenBothVariants_whenMappingError_thenOnlyFailureChanges() {
        assertSame(
            expected = success,
            actual = success.mapFailure { fail(message = "Transformed a success") },
        )
        assertEquals(
            expected = Output.Failure(error = "no note"),
            actual = failure.mapFailure { "no note" },
        )
    }

    @Test
    fun givenListResults_whenMappingEachItem_thenOnlySuccessItemsChange() {
        val notes: Output<List<String>, NotesError> = Output.Success(data = listOf("a", "note"))
        val empty: Output<List<String>, NotesError> = Output.Success(data = emptyList())
        val failed: Output<List<String>, NotesError> = Output.Failure(error = NotesError.Offline)
        assertEquals(
            expected = Output.Success(data = listOf(1, 4)),
            actual = notes.mapEach { it.length },
        )
        val mappedEmpty: Output<List<Int>, NotesError> = empty.mapEach {
            fail(message = "Transformed an empty list")
        }
        assertEquals(
            expected = Output.Success(data = emptyList()),
            actual = mappedEmpty,
        )
        assertSame(
            expected = failed,
            actual = failed.mapEach { fail(message = "Transformed a failure") },
        )
    }

    @Test
    fun givenBothVariants_whenFlatMapping_thenSuccessUsesNextResultAndFailureShortCircuits() {
        val next: Output<Int, NotesError> = Output.Failure(error = NotesError.Offline)
        assertEquals(
            expected = Output.Success(data = 4),
            actual = success.flatMap { Output.Success(data = it.length) },
        )
        assertSame(
            expected = next,
            actual = success.flatMap { next },
        )
        assertSame(
            expected = failure,
            actual = failure.flatMap { fail(message = "Continued after a failure") },
        )
    }

    @Test
    fun givenBothVariants_whenFolding_thenOnlyMatchingBranchRuns() {
        assertEquals(
            expected = 4,
            actual = success.fold(
                onSuccess = { it.length },
                onFailure = { fail(message = "Folded as a failure") },
            ),
        )
        assertEquals(
            expected = NotesError.Missing(id = 7),
            actual = failure.fold(
                onSuccess = { fail(message = "Folded as a success") },
                onFailure = { it },
            ),
        )
    }

    @Test
    fun givenBothVariants_whenAccessingNullableValues_thenOnlyPresentValueIsReturned() {
        assertEquals(
            expected = "note",
            actual = success.getOrNull(),
        )
        assertNull(actual = success.errorOrNull())
        assertNull(actual = failure.getOrNull())
        assertEquals(
            expected = NotesError.Missing(id = 7),
            actual = failure.errorOrNull(),
        )
    }

    @Test
    fun givenBothVariants_whenConvertingToUnit_thenOnlySuccessDiscardsItsData() {
        assertEquals(
            expected = Output.Success(data = Unit),
            actual = success.toUnit(),
        )
        assertSame<Output<*, NotesError>>(
            expected = failure,
            actual = failure.toUnit(),
        )
    }

    @Test
    fun givenFailureWithoutData_whenWideningOutput_thenErrorIsPreserved() {
        val narrow: Output<Nothing, NotesError.Missing> = Output.Failure(error = NotesError.Missing(id = 7))
        val wide: Output<String, NotesError> = narrow
        assertSame(
            expected = narrow,
            actual = wide,
        )
        assertTrue(actual = wide.isFailure())
    }
}
