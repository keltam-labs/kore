package com.keltam.kore

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.handler.uiStateHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ResourceStateTest {
    @Test
    fun givenSuccess_whenNextPageLoadsAndArrives_thenCombinesTheData() {
        val firstPage: ResourceState<List<Int>> = successResource(data = listOf(1, 2))

        val loading = firstPage.toLoadMoreOrLoading()
        val next = loading.toSuccess(data = listOf(element = 3)) { old, new -> old + new }

        assertIs<ResourceState.LoadMore<List<Int>>>(value = loading)
        assertEquals(
            expected = listOf(1, 2, 3),
            actual = next.unwrap(),
        )
    }

    @Test
    fun givenErrorWithoutData_whenRetried_thenLoading() {
        val failed: ResourceState<List<Int>> = errorResource(
            error = "sin red",
            cause = IllegalStateException(),
        )

        assertIs<ResourceState.Loading<List<Int>>>(value = failed.toLoadMoreOrLoading())
        assertNull(actual = failed.unwrapOrNull())
    }

    @Test
    fun givenErrorWithCause_whenTransformed_thenKeepsMessageAndCause() {
        val cause = IllegalStateException("x")
        val failed: ResourceState<Int> = errorResource(
            data = 2,
            error = "falló",
            cause = cause,
        )

        val transformed = failed.transform { it * 10 }

        assertIs<ResourceState.Error<Int>>(value = transformed)
        assertEquals(
            expected = 20,
            actual = transformed.data,
        )
        assertEquals(
            expected = "falló",
            actual = transformed.error,
        )
        assertEquals(
            expected = cause,
            actual = transformed.cause,
        )
    }

    // Igualdad

    @Test
    fun givenTwoStatesWithTheSameData_whenCompared_thenAreEqualWithTheSameHash() {
        val cause = IllegalStateException("x")
        val pairs = listOf(
            successResource(data = listOf(1, 2)) to successResource(data = listOf(1, 2)),
            loadMoreResource(data = listOf(element = 1)) to loadMoreResource(data = listOf(element = 1)),
            errorResource(
                data = 1,
                error = "falló",
                cause = cause,
            ) to
                errorResource(
                    data = 1,
                    error = "falló",
                    cause = cause,
                ),
            loadingResource<Int>() to loadingResource<Int>(),
            noneResource<Int>() to noneResource<Int>(),
        )

        pairs.forEach { (first, second) ->
            assertEquals(
                expected = first,
                actual = second,
            )
            assertEquals(
                expected = first.hashCode(),
                actual = second.hashCode(),
            )
        }
    }

    @Test
    fun givenStatesThatDifferInVariantOrData_whenCompared_thenAreNotEqual() {
        assertNotEquals(
            illegal = successResource(data = 1),
            actual = successResource(data = 2),
        )
        assertNotEquals<ResourceState<Int>>(
            illegal = successResource(data = 1),
            actual = loadMoreResource(data = 1),
        )
        assertNotEquals<ResourceState<Int>>(
            illegal = errorResource(data = 1),
            actual = successResource(data = 1),
        )
        assertNotEquals(
            illegal = errorResource<Int>(error = "a"),
            actual = errorResource(error = "b"),
        )
        assertNotEquals<ResourceState<Int>>(
            illegal = loadingResource(),
            actual = noneResource(),
        )
    }

    @Test
    fun givenErrorsWithEqualCausesButDifferentInstances_whenCompared_thenAreNotEqual() {
        val first = errorResource<Int>(
            error = "falló",
            cause = IllegalStateException("x"),
        )
        val second = errorResource<Int>(
            error = "falló",
            cause = IllegalStateException("x"),
        )

        assertNotEquals(
            illegal = first,
            actual = second,
        )
    }

    @Test
    fun givenLoadingOfDifferentTypes_whenCompared_thenAreEqual() {
        // El tipo no existe en ejecución: un Loading no tiene nada que lo distinga de otro.
        assertEquals<Any>(
            expected = loadingResource<Int>(),
            actual = loadingResource<String>(),
        )
    }

    @Test
    fun givenEachVariant_whenConvertedToString_thenShowsItsData() {
        assertEquals(
            expected = "Success(data=[1, 2])",
            actual = successResource(data = listOf(1, 2)).toString(),
        )
        assertEquals(
            expected = "LoadMore(data=1)",
            actual = loadMoreResource(data = 1).toString(),
        )
        assertEquals(
            expected = "Error(data=null, error=falló, cause=null)",
            actual = errorResource<Int>(error = "falló").toString(),
        )
        assertEquals(
            expected = "Loading",
            actual = loadingResource<Int>().toString(),
        )
        assertEquals(
            expected = "None",
            actual = noneResource<Int>().toString(),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenUiStateWithLoading_whenLoadingIsAssignedAgain_thenDoesNotEmit() = runTest {
        val handler = uiStateHandler(savedStateHandle = SavedStateHandle()) { ScreenState(items = loadingResource()) }
        val emitted = mutableListOf<ScreenState>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            handler.uiStateFlow.collect { emitted += it }
        }

        handler.updateUiState { copy(items = loadingResource()) }
        handler.setUiState(uiState = ScreenState(items = loadingResource()))
        handler.updateUiState { copy(items = successResource(data = listOf(element = 1))) }
        handler.updateUiState { copy(items = successResource(data = listOf(element = 1))) }

        assertEquals(
            expected = listOf(
                ScreenState(
                    items = loadingResource(),
                ),
                ScreenState(items = successResource(data = listOf(element = 1))),
            ),
            actual = emitted,
        )
    }

    // Construcción y tipo

    @Test
    fun givenBuilders_whenCalled_thenBuildEachVariantWithItsDefaults() {
        assertEquals(
            expected = ResourceState.Success(data = 1),
            actual = successResource(data = 1),
        )
        assertEquals(
            expected = ResourceState.LoadMore(data = 1),
            actual = loadMoreResource(data = 1),
        )
        assertEquals(
            expected = ResourceState.Error<Int>(
                data = null,
                error = "",
                cause = null,
            ),
            actual = errorResource(),
        )
        assertEquals(
            expected = ResourceState.Loading<Int>(),
            actual = loadingResource(),
        )
        assertSame(
            expected = ResourceState.None,
            actual = noneResource<Int>(),
        )
    }

    @Test
    fun givenEachVariant_whenAskingItsKind_thenOnlyItsPredicatesAreTrue() {
        val success: ResourceState<Int> = successResource(data = 1)
        val loadMore: ResourceState<Int> = loadMoreResource(data = 1)
        val loading: ResourceState<Int> = loadingResource()
        val error: ResourceState<Int> = errorResource()
        val none: ResourceState<Int> = noneResource()
        val all = listOf(success, loadMore, loading, error, none)

        assertEquals(
            expected = listOf(true, false, false, false, false),
            actual = all.map { it.isSuccess() },
        )
        assertEquals(
            expected = listOf(false, true, true, true, true),
            actual = all.map { it.isNotSuccess() },
        )
        assertEquals(
            expected = listOf(false, true, true, false, false),
            actual = all.map { it.isLoadingOrLoadMore() },
        )
        assertEquals(
            expected = listOf(false, false, false, true, false),
            actual = all.map { it.isError() },
        )
        assertEquals(
            expected = listOf(false, false, false, false, true),
            actual = all.map { it.isNone() },
        )
    }

    // toSuccess

    @Test
    fun givenStateWithData_whenToSuccessWithoutCombine_thenReplacesTheData() {
        val loadingMore: ResourceState<List<Int>> = loadMoreResource(data = listOf(element = 1))

        assertEquals(
            expected = successResource(data = listOf(element = 2)),
            actual = loadingMore.toSuccess(data = listOf(element = 2)),
        )
    }

    @Test
    fun givenStateWithoutData_whenToSuccessWithCombine_thenKeepsOnlyTheNewDataWithoutCombining() {
        val withoutData =
            listOf<ResourceState<List<Int>>>(loadingResource(), noneResource(), errorResource(error = "x"))
        var combined = 0

        withoutData.forEach { state ->
            val next = state.toSuccess(data = listOf(element = 3)) { old, new ->
                combined++
                old + new
            }
            assertEquals(
                expected = successResource(data = listOf(element = 3)),
                actual = next,
            )
        }
        assertEquals(
            expected = 0,
            actual = combined,
        )
    }

    @Test
    fun givenErrorWithPreviousData_whenToSuccessWithCombine_thenCombinesThem() {
        val failedNextPage: ResourceState<List<Int>> = errorResource(
            data = listOf(1, 2),
            error = "sin red",
        )

        val next = failedNextPage.toSuccess(data = listOf(element = 3)) { old, new -> old + new }

        assertEquals(
            expected = successResource(data = listOf(1, 2, 3)),
            actual = next,
        )
    }

    @Test
    fun givenSuccessOrLoadMoreWithNullData_whenToSuccessWithCombine_thenCombinesWithNull() {
        // Con un T que admite null, null es un dato previo: se combina con él en vez de descartarlo.
        val withNullData =
            listOf<ResourceState<List<Int>?>>(successResource(data = null), loadMoreResource(data = null))

        withNullData.forEach { state ->
            val next = state.toSuccess(data = listOf(element = 3)) { old, new ->
                listOf(element = old?.size ?: -1) +
                    new.orEmpty()
            }
            assertEquals(
                expected = successResource(data = listOf(-1, 3)),
                actual = next,
                message = "desde $state",
            )
        }
    }

    // toLoadMoreOrLoading

    @Test
    fun givenEachVariant_whenToLoadMoreOrLoading_thenKeepsTheDataIfThereIsAny() {
        val transitions = listOf<Pair<ResourceState<Int>, ResourceState<Int>>>(
            successResource(data = 1) to loadMoreResource(data = 1),
            errorResource(
                data = 1,
                error = "x",
            ) to loadMoreResource(data = 1),
            errorResource<Int>(error = "x") to loadingResource<Int>(),
            loadMoreResource(data = 1) to loadMoreResource(data = 1),
            loadingResource<Int>() to loadingResource<Int>(),
            noneResource<Int>() to loadingResource<Int>(),
        )

        transitions.forEach { (from, expected) ->
            assertEquals(
                expected = expected,
                actual = from.toLoadMoreOrLoading(),
                message = "desde $from",
            )
        }
    }

    // unwrap y containsData

    @Test
    fun givenSuccessOrLoadMore_whenUnwrap_thenReturnsTheData() {
        assertEquals(
            expected = 1,
            actual = successResource(data = 1).unwrap(),
        )
        assertEquals(
            expected = 1,
            actual = loadMoreResource(data = 1).unwrap(),
        )
    }

    @Test
    fun givenSuccessOrLoadMoreWithNullData_whenUnwrap_thenReturnsNull() {
        // Con un T que admite null, null es un dato: containsData y unwrap coinciden en que lo hay.
        val withNullData = listOf<ResourceState<Int?>>(successResource(data = null), loadMoreResource(data = null))

        withNullData.forEach { state ->
            assertTrue(
                actual = state.containsData(),
                message = "desde $state",
            )
            assertNull(
                actual = state.unwrap(),
                message = "desde $state",
            )
        }
    }

    @Test
    fun givenErrorWithPreviousData_whenUnwrap_thenReturnsThePreviousData() {
        assertEquals(
            expected = 1,
            actual = errorResource(
                data = 1,
                error = "x",
            ).unwrap(),
        )
    }

    @Test
    fun givenErrorWithoutData_whenUnwrap_thenThrowsSayingItHasNoData() {
        val failed: ResourceState<Int> = errorResource(error = "x")

        val error = assertFailsWith<IllegalStateException> { failed.unwrap() }

        assertEquals(
            expected = "Error(data=null, error=x, cause=null) no tiene datos",
            actual = error.message,
        )
    }

    @Test
    fun givenLoading_whenUnwrap_thenThrowsSayingItHasNoData() {
        val loading: ResourceState<Int> = loadingResource()

        val error = assertFailsWith<IllegalStateException> { loading.unwrap() }

        assertEquals(
            expected = "Loading no tiene datos",
            actual = error.message,
        )
    }

    @Test
    fun givenNone_whenUnwrap_thenThrowsSayingItHasNoData() {
        val none: ResourceState<Int> = noneResource()

        val error = assertFailsWith<IllegalStateException> { none.unwrap() }

        assertEquals(
            expected = "None no tiene datos",
            actual = error.message,
        )
    }

    @Test
    fun givenEachVariant_whenContainsData_thenTrueOnlyIfItHasData() {
        val expected = listOf<Pair<ResourceState<Int>, Boolean>>(
            successResource(data = 1) to true,
            loadMoreResource(data = 1) to true,
            errorResource(
                data = 1,
                error = "x",
            ) to true,
            errorResource<Int>(error = "x") to false,
            loadingResource<Int>() to false,
            noneResource<Int>() to false,
        )

        expected.forEach { (state, contains) ->
            assertEquals(
                expected = contains,
                actual = state.containsData(),
                message = "desde $state",
            )
        }
    }

    // transform

    @Test
    fun givenEachVariant_whenTransformed_thenKeepsTheVariantAndTransformsTheData() {
        val transitions = listOf<Pair<ResourceState<Int>, ResourceState<String>>>(
            successResource(data = 1) to successResource(data = "1"),
            loadMoreResource(data = 2) to loadMoreResource(data = "2"),
            errorResource<Int>(error = "x") to errorResource<String>(error = "x"),
            loadingResource<Int>() to loadingResource<String>(),
            noneResource<Int>() to noneResource<String>(),
        )

        transitions.forEach { (from, expected) ->
            assertEquals(
                expected = expected,
                actual = from.transform { it.toString() },
                message = "desde $from",
            )
        }
    }

    @Test
    fun givenStateWithoutData_whenTransformed_thenDoesNotCallTheTransformer() {
        val withoutData = listOf<ResourceState<Int>>(loadingResource(), noneResource(), errorResource(error = "x"))
        var calls = 0

        withoutData.forEach { state ->
            state.transform {
                calls++
                it
            }
        }

        assertEquals(
            expected = 0,
            actual = calls,
        )
    }

    private data class ScreenState(
        val items: ResourceState<List<Int>>,
    ) : UiState
}
