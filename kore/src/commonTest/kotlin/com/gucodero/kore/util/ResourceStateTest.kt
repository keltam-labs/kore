package com.gucodero.kore.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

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
}
