package com.keltam.kore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

// Resultados de origin/main (b2dd0107) en JVM.
class KoreSpecCompatibilityTest {
    @Test
    fun givenMalformedFragments_whenNormalizingOrAssembling_thenPreservesFailureClass() {
        val cases = mapOf(
            """[{"id":"app"},null]""" to IllegalArgumentException::class,
            """[{"id":"app"},1]""" to IllegalArgumentException::class,
            "[]" to NoSuchElementException::class,
            "[{},{}]" to IllegalArgumentException::class,
            "[null]" to IllegalArgumentException::class,
            "[1]" to IllegalArgumentException::class,
            "{}" to IllegalArgumentException::class,
        )
        for (version in 2..4) {
            for ((modules, expected) in cases) {
                val json = """{"schemaVersion":$version,"modules":$modules}"""
                assertEquals(
                    expected = expected,
                    actual = assertFails { normalizeKoreSpecModule(json = json) }::class,
                    message = json,
                )
                assertEquals(
                    expected = expected,
                    actual = assertFails { assembleKoreSpec(moduleSpecs = mapOf(pair = "app" to json)) }::class,
                    message = json,
                )
            }
        }
    }

    @Test
    fun givenMissingModules_whenAssembling_thenChecksVersionFirst() {
        for ((version, expected) in mapOf(4 to NoSuchElementException::class, 5 to IllegalArgumentException::class)) {
            val json = """{"schemaVersion":$version}"""
            assertEquals(
                expected = expected,
                actual = assertFails { assembleKoreSpec(moduleSpecs = mapOf(pair = "app" to json)) }::class,
                message = json,
            )
        }
    }

    @Test
    fun givenSparseLegacyModule_whenAssembling_thenPreservesExactText() {
        val module = """{"modules":[null],"viewModels":[7],"apis":[null,{"ktorfit":"old"}]}"""
        val updated = """{"modules":[null],"viewModels":[7],"apis":[null,{"client":"old"}]}"""
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[$updated]}""",
            actual = assembleKoreSpec(moduleSpecs = mapOf(pair = "app" to module)),
        )
    }
}
