package com.gucodero.kore.compiler

import com.gucodero.kore.compiler.resolver.withoutPairedExpects
import kotlin.test.Test
import kotlin.test.assertEquals

class ExpectActualTest {
    @Test
    fun givenExpectAndActual_thenKeepsActualAndAnyRealOverloads() {
        val expect = "expect fun create()"
        val actual = "actual fun create()"
        val overload = "fun create(name: String)"
        val expectsOf: (String) -> Sequence<String> = { if (it == actual) sequenceOf(expect) else emptySequence() }

        assertEquals(listOf(actual), listOf(expect, actual).withoutPairedExpects(expectsOf))
        assertEquals(listOf(expect), listOf(expect).withoutPairedExpects(expectsOf))
        assertEquals(listOf(actual, overload), listOf(expect, actual, overload).withoutPairedExpects(expectsOf))
    }
}
