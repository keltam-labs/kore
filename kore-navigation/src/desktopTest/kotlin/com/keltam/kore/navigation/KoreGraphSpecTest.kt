package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

// Resultados de origin/main (b2dd0107) en JVM.
@OptIn(KoreInternalApi::class)
class KoreGraphSpecTest {
    private fun graph(json: String): String = koreGraphSpec(
        moduleJson = json,
        graphs = mapOf(pair = "Main" to Main),
    )

    @Test
    fun givenMalformedGraphModule_whenResolving_thenPreservesFailureClass() {
        val cases = mapOf(
            "{}" to NullPointerException::class,
            """{"graphs":null}""" to ClassCastException::class,
            """{"graphs":[{}]}""" to NoSuchElementException::class,
            """{"graphs":[{"name":[]}]}""" to IllegalArgumentException::class,
            """{"schemaVersion":4,"modules":[{"graphs":[]}]}""" to NullPointerException::class,
            """{"graphs":[],"screens":[{}]}""" to NoSuchElementException::class,
            """{"graphs":[],"screens":[{"graph":"Main"}]}""" to NoSuchElementException::class,
            """{"graphs":[],"screens":[{"graph":"Main","route":null}]}""" to IllegalArgumentException::class,
            """{"graphs":[],"screens":[{"graph":"Main","route":{}}]}""" to NoSuchElementException::class,
            """{"graphs":[],"screens":[{"graph":"Main","route":{"name":"R"}}]}""" to NoSuchElementException::class,
        )
        for ((json, expected) in cases) {
            assertEquals(
                expected = expected,
                actual = assertFails { graph(json = json) }::class,
                message = json,
            )
        }
    }

    @Test
    fun givenNonPrimitiveScreenFields_whenResolving_thenPreservesFailureClass() {
        val fields = listOf(""""shell":{}""", """"transition":[]""", """"guards":[{}]""")
        for (field in fields) {
            val screen = """{"graph":"Main","route":{"name":"R"},"kind":"Screen",$field}"""
            val json = """{"graphs":[],"screens":[$screen]}"""
            assertEquals(
                expected = IllegalArgumentException::class,
                actual = assertFails { graph(json = json) }::class,
                message = json,
            )
        }
    }

    @Test
    fun givenMixedGuards_whenResolving_thenPreservesExactText() {
        val screen = """{"graph":"Main","route":{"name":"R"},"kind":"Screen","guards":[1,"1",null]}"""
        val resolved = """{"name":"Main","host":"com.keltam.kore.navigation.MainHost","guards":[]}"""
        val updated = """{"graph":"Main","route":{"name":"R"},"kind":"Screen","guards":["1","null"]}"""
        assertEquals(
            expected = """{"graphs":[$resolved],"screens":[$updated]}""",
            actual = graph(json = """{"graphs":[{"name":"Main"}],"screens":[$screen]}"""),
        )
    }

    @Test
    fun givenMalformedAppModule_whenAssembling_thenPreservesFailureClass() {
        val cases = mapOf(
            "{}" to NoSuchElementException::class,
            """{"viewModels":null}""" to ClassCastException::class,
            """{"viewModels":[null]}""" to IllegalArgumentException::class,
            """{"viewModels":[{}]}""" to NoSuchElementException::class,
            """{"viewModels":[],"screens":[1]}""" to IllegalArgumentException::class,
            """{"viewModels":[],"screens":[{}]}""" to NoSuchElementException::class,
            """{"viewModels":[],"screens":[{"viewModel":"VM"}]}""" to NoSuchElementException::class,
            """{"viewModels":[],"screens":[{"viewModel":"VM","description":{}}]}""" to IllegalArgumentException::class,
            """{"viewModels":[],"screens":[{},{"route":null}]}""" to IllegalArgumentException::class,
        )
        for ((json, expected) in cases) {
            assertEquals(
                expected = expected,
                actual = assertFails { koreAppSpec(moduleSpecs = mapOf(pair = "app" to json)) }::class,
                message = json,
            )
        }
    }

    @Test
    fun givenSingleScreenWithoutRoute_whenAssembling_thenPreservesExactText() {
        val screens = """[{"viewModel":"VM","description":7}]"""
        val module = """{"screens":$screens,"viewModels":[{"name":"VM"}]}"""
        val updated = """{"screens":$screens,"viewModels":[{"name":"VM","description":7}]}"""
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[$updated]}""",
            actual = koreAppSpec(moduleSpecs = mapOf(pair = "app" to module)),
        )
    }
}
