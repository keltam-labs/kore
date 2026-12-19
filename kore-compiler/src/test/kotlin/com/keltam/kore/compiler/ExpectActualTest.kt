package com.keltam.kore.compiler

import com.keltam.kore.compiler.resolver.withoutPairedExpects
import kotlin.test.Test
import kotlin.test.assertEquals

class ExpectActualTest {
    @Test
    fun givenExpectAndActual_thenKeepsActualAndAnyRealOverloads() {
        val expect = "expect fun create()"
        val actual = "actual fun create()"
        val overload = "fun create(name: String)"
        val expectsOf: (String) -> Sequence<String> = {
            if (it ==
                actual
            ) {
                sequenceOf(element = expect)
            } else {
                emptySequence()
            }
        }

        assertEquals(
            expected = listOf(element = actual),
            actual = listOf(expect, actual).withoutPairedExpects(expectsOf = expectsOf),
        )
        assertEquals(
            expected = listOf(element = expect),
            actual = listOf(element = expect).withoutPairedExpects(expectsOf = expectsOf),
        )
        assertEquals(
            expected = listOf(actual, overload),
            actual = listOf(expect, actual, overload).withoutPairedExpects(expectsOf = expectsOf),
        )
    }
}
