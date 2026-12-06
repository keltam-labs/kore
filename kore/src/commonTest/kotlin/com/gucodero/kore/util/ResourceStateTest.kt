package com.gucodero.kore.util

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.handler.UiState
import com.gucodero.kore.handler.uiStateHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ResourceStateTest {

    @Test
    fun givenSuccess_whenNextPageLoadsAndArrives_thenCombinesTheData() {
        val firstPage: ResourceState<List<Int>> = successResource(listOf(1, 2))

        val loading = firstPage.toLoadMoreOrLoading()
        val next = loading.toSuccess(listOf(3)) { old, new -> old + new }

        assertIs<ResourceState.LoadMore<List<Int>>>(loading)
        assertEquals(listOf(1, 2, 3), next.unwrap())
    }

    @Test
    fun givenErrorWithoutData_whenRetried_thenLoading() {
        val failed: ResourceState<List<Int>> = errorResource(error = "sin red", cause = IllegalStateException())

        assertIs<ResourceState.Loading<List<Int>>>(failed.toLoadMoreOrLoading())
        assertNull(failed.unwrapOrNull())
    }

    @Test
    fun givenErrorWithCause_whenTransformed_thenKeepsMessageAndCause() {
        val cause = IllegalStateException("x")
        val failed: ResourceState<Int> = errorResource(data = 2, error = "falló", cause = cause)

        val transformed = failed.transform { it * 10 }

        assertIs<ResourceState.Error<Int>>(transformed)
        assertEquals(20, transformed.data)
        assertEquals("falló", transformed.error)
        assertEquals(cause, transformed.cause)
    }

    // Igualdad

    @Test
    fun givenTwoStatesWithTheSameData_whenCompared_thenAreEqualWithTheSameHash() {
        val cause = IllegalStateException("x")
        val pairs = listOf(
            successResource(listOf(1, 2)) to successResource(listOf(1, 2)),
            loadMoreResource(listOf(1)) to loadMoreResource(listOf(1)),
            errorResource(data = 1, error = "falló", cause = cause) to
                errorResource(data = 1, error = "falló", cause = cause),
            loadingResource<Int>() to loadingResource<Int>(),
            noneResource<Int>() to noneResource<Int>(),
        )

        pairs.forEach { (first, second) ->
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode())
        }
    }

    @Test
    fun givenStatesThatDifferInVariantOrData_whenCompared_thenAreNotEqual() {
        assertNotEquals(successResource(1), successResource(2))
        assertNotEquals<ResourceState<Int>>(successResource(1), loadMoreResource(1))
        assertNotEquals<ResourceState<Int>>(errorResource(data = 1), successResource(1))
        assertNotEquals(errorResource<Int>(error = "a"), errorResource(error = "b"))
        assertNotEquals<ResourceState<Int>>(loadingResource(), noneResource())
    }

    @Test
    fun givenErrorsWithEqualCausesButDifferentInstances_whenCompared_thenAreNotEqual() {
        val first = errorResource<Int>(error = "falló", cause = IllegalStateException("x"))
        val second = errorResource<Int>(error = "falló", cause = IllegalStateException("x"))

        assertNotEquals(first, second)
    }

    @Test
    fun givenLoadingOfDifferentTypes_whenCompared_thenAreEqual() {
        // El tipo no existe en ejecución: un Loading no tiene nada que lo distinga de otro.
        assertEquals<Any>(loadingResource<Int>(), loadingResource<String>())
    }

    @Test
    fun givenEachVariant_whenConvertedToString_thenShowsItsData() {
        assertEquals("Success(data=[1, 2])", successResource(listOf(1, 2)).toString())
        assertEquals("LoadMore(data=1)", loadMoreResource(1).toString())
        assertEquals("Error(data=null, error=falló, cause=null)", errorResource<Int>(error = "falló").toString())
        assertEquals("Loading", loadingResource<Int>().toString())
        assertEquals("None", noneResource<Int>().toString())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenUiStateWithLoading_whenLoadingIsAssignedAgain_thenDoesNotEmit() = runTest {
        val handler = uiStateHandler(SavedStateHandle()) { ScreenState(items = loadingResource()) }
        val emitted = mutableListOf<ScreenState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            handler.uiStateFlow.collect { emitted += it }
        }

        handler.updateUiState { copy(items = loadingResource()) }
        handler.setUiState(ScreenState(items = loadingResource()))
        handler.updateUiState { copy(items = successResource(listOf(1))) }
        handler.updateUiState { copy(items = successResource(listOf(1))) }

        assertEquals(
            listOf(ScreenState(items = loadingResource()), ScreenState(items = successResource(listOf(1)))),
            emitted,
        )
    }

    // Construcción y tipo

    @Test
    fun givenBuilders_whenCalled_thenBuildEachVariantWithItsDefaults() {
        assertEquals(ResourceState.Success(1), successResource(1))
        assertEquals(ResourceState.LoadMore(1), loadMoreResource(1))
        assertEquals(ResourceState.Error<Int>(data = null, error = "", cause = null), errorResource())
        assertEquals(ResourceState.Loading<Int>(), loadingResource())
        assertSame(ResourceState.None, noneResource<Int>())
    }

    @Test
    fun givenEachVariant_whenAskingItsKind_thenOnlyItsPredicatesAreTrue() {
        val success: ResourceState<Int> = successResource(1)
        val loadMore: ResourceState<Int> = loadMoreResource(1)
        val loading: ResourceState<Int> = loadingResource()
        val error: ResourceState<Int> = errorResource()
        val none: ResourceState<Int> = noneResource()
        val all = listOf(success, loadMore, loading, error, none)

        assertEquals(listOf(true, false, false, false, false), all.map { it.isSuccess() })
        assertEquals(listOf(false, true, true, true, true), all.map { it.isNotSuccess() })
        assertEquals(listOf(false, true, true, false, false), all.map { it.isLoadingOrLoadMore() })
        assertEquals(listOf(false, false, false, true, false), all.map { it.isError() })
        assertEquals(listOf(false, false, false, false, true), all.map { it.isNone() })
    }

    // toSuccess

    @Test
    fun givenStateWithData_whenToSuccessWithoutCombine_thenReplacesTheData() {
        val loadingMore: ResourceState<List<Int>> = loadMoreResource(listOf(1))

        assertEquals(successResource(listOf(2)), loadingMore.toSuccess(listOf(2)))
    }

    @Test
    fun givenStateWithoutData_whenToSuccessWithCombine_thenKeepsOnlyTheNewDataWithoutCombining() {
        val withoutData =
            listOf<ResourceState<List<Int>>>(loadingResource(), noneResource(), errorResource(error = "x"))
        var combined = 0

        withoutData.forEach { state ->
            val next = state.toSuccess(listOf(3)) { old, new -> combined++; old + new }
            assertEquals(successResource(listOf(3)), next)
        }
        assertEquals(0, combined)
    }

    @Test
    fun givenErrorWithPreviousData_whenToSuccessWithCombine_thenCombinesThem() {
        val failedNextPage: ResourceState<List<Int>> = errorResource(data = listOf(1, 2), error = "sin red")

        val next = failedNextPage.toSuccess(listOf(3)) { old, new -> old + new }

        assertEquals(successResource(listOf(1, 2, 3)), next)
    }

    // toLoadMoreOrLoading

    @Test
    fun givenEachVariant_whenToLoadMoreOrLoading_thenKeepsTheDataIfThereIsAny() {
        val transitions = listOf<Pair<ResourceState<Int>, ResourceState<Int>>>(
            successResource(1) to loadMoreResource(1),
            errorResource(data = 1, error = "x") to loadMoreResource(1),
            errorResource<Int>(error = "x") to loadingResource<Int>(),
            loadMoreResource(1) to loadMoreResource(1),
            loadingResource<Int>() to loadingResource<Int>(),
            noneResource<Int>() to loadingResource<Int>(),
        )

        transitions.forEach { (from, expected) -> assertEquals(expected, from.toLoadMoreOrLoading(), "desde $from") }
    }

    // toLoadingWhenNotSuccess

    @Test
    fun givenSuccess_whenToLoadingWhenNotSuccess_thenStaysTheSame() {
        val success: ResourceState<Int> = successResource(1)

        assertSame(success, success.toLoadingWhenNotSuccess())
    }

    @Test
    fun givenAnyOtherVariant_whenToLoadingWhenNotSuccess_thenLoadingEvenIfItHadData() {
        // LoadMore y un Error con datos también pasan a Loading y pierden los datos que tenían.
        val others = listOf<ResourceState<Int>>(
            loadMoreResource(1),
            errorResource(data = 1, error = "x"),
            errorResource(error = "x"),
            loadingResource(),
            noneResource(),
        )

        others.forEach { assertEquals(loadingResource(), it.toLoadingWhenNotSuccess(), "desde $it") }
    }

    // ifNotNone

    @Test
    fun givenNone_whenIfNotNone_thenDoesNotRunTheBlock() {
        val none: ResourceState<Int> = noneResource()
        var ran = false

        val result = none.ifNotNone { ran = true; successResource(1) }

        assertSame(ResourceState.None, result)
        assertFalse(ran)
    }

    @Test
    fun givenAnyOtherVariant_whenIfNotNone_thenReturnsTheBlockResult() {
        val loading: ResourceState<Int> = loadingResource()

        val result = loading.ifNotNone { successResource(1) }

        assertEquals(successResource(1), result)
    }

    // unwrap y containsData

    @Test
    fun givenStateWithData_whenUnwrap_thenReturnsTheData() {
        assertEquals(1, successResource(1).unwrap())
        assertEquals(1, loadMoreResource(1).unwrap())
        assertEquals(1, errorResource(data = 1).unwrap())
    }

    @Test
    fun givenStateWithoutData_whenUnwrap_thenThrows() {
        val withoutData = listOf<ResourceState<Int>>(loadingResource(), noneResource(), errorResource(error = "x"))

        withoutData.forEach { assertFailsWith<IllegalStateException>("desde $it") { it.unwrap() } }
    }

    @Test
    fun givenSuccessWithNullData_whenUnwrap_thenThrowsAlthoughItContainsData() {
        // Con un T que admite null, Success(null) cuenta como que tiene datos, pero unwrap lo trata como vacío.
        val success: ResourceState<Int?> = successResource(null)

        assertTrue(success.containsData())
        assertFailsWith<IllegalStateException> { success.unwrap() }
    }

    @Test
    fun givenEachVariant_whenContainsData_thenTrueOnlyIfItHasData() {
        val expected = listOf<Pair<ResourceState<Int>, Boolean>>(
            successResource(1) to true,
            loadMoreResource(1) to true,
            errorResource(data = 1, error = "x") to true,
            errorResource<Int>(error = "x") to false,
            loadingResource<Int>() to false,
            noneResource<Int>() to false,
        )

        expected.forEach { (state, contains) -> assertEquals(contains, state.containsData(), "desde $state") }
    }

    // transform

    @Test
    fun givenEachVariant_whenTransformed_thenKeepsTheVariantAndTransformsTheData() {
        val transitions = listOf<Pair<ResourceState<Int>, ResourceState<String>>>(
            successResource(1) to successResource("1"),
            loadMoreResource(2) to loadMoreResource("2"),
            errorResource<Int>(error = "x") to errorResource<String>(error = "x"),
            loadingResource<Int>() to loadingResource<String>(),
            noneResource<Int>() to noneResource<String>(),
        )

        transitions.forEach { (from, expected) ->
            assertEquals(expected, from.transform { it.toString() }, "desde $from")
        }
    }

    @Test
    fun givenStateWithoutData_whenTransformed_thenDoesNotCallTheTransformer() {
        val withoutData = listOf<ResourceState<Int>>(loadingResource(), noneResource(), errorResource(error = "x"))
        var calls = 0

        withoutData.forEach { state -> state.transform { calls++; it } }

        assertEquals(0, calls)
    }

    private data class ScreenState(val items: ResourceState<List<Int>>) : UiState
}
