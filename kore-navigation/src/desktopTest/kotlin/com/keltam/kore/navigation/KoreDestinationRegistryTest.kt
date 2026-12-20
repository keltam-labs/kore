package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KoreDestinationRegistryTest {
    @AfterTest
    fun closeKoin() = closeNavigation()

    @Test
    fun givenNoShellScreen_whenGraphShellIsMissing_thenRegistryRejectsGraph() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                destinations = listOf(
                    element = testDestination<Home>(
                        serialName = "home",
                        graph = WithFrame,
                        shell = null,
                    ) {},
                ),
            )
        }
        assertTrue(actual = error.message.orEmpty().contains(other = "Missing shell implementation"))
    }

    @Test
    fun givenSerialRoutes_whenResolving_thenDistinguishesUnknownTypeFromInvalidJson() {
        val registry = testRegistry()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = RecordRoute(id = 7)),
            actual = registry.resolveRoute(
                type = "record",
                json = """{"id":7}""",
            ),
        )
        assertEquals(
            expected = KoreNavigationResult.UnknownRoute,
            actual = registry.resolveRoute(
                type = "unknown",
                json = "{",
            ),
        )
        val error =
            assertIs<KoreNavigationResult.InvalidArguments>(
                value = registry.resolveRoute(
                    type = "record",
                    json = "{",
                ),
            )
        assertEquals(
            expected = "",
            actual = error.violations.single().field,
        )
    }

    @Test
    fun givenConstructorCheck_whenResolvingInvalidRoute_thenReportsInvalidArguments() {
        val result = testRegistry().resolveRoute(
            type = "record",
            json = """{"id":-1}""",
        )
        assertIs<KoreNavigationResult.InvalidArguments>(value = result)
        assertEquals(
            expected = "id must be positive or zero",
            actual = result.violations.single().message,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenKeysWithSameSimpleName_whenGeneratingSpec_thenUsesQualifiedNames() {
        val graph = object : KoreGraph(guards = listOf(First.Session, Second.Session)) {}
        val names = mapOf<KClass<*>, String>(
            First.Session::class to "First.Session",
            Second.Session::class to "Second.Session",
        )
        val json = koreGraphSpec(
            moduleJson = graphModule,
            graphs = mapOf(
                pair =
                    "Main" to graph,
            ),
            keyNames = names,
        )
        val guards = Json
            .parseToJsonElement(string = json)
            .jsonObject
            .getValue(key = "graphs")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "guards")
            .jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(
            expected = listOf("First.Session", "Second.Session"),
            actual = guards,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenUnregisteredKey_whenGeneratingSpec_thenUsesSimpleNameAndBuiltInHostName() {
        val graph = object : KoreGraph(guards = listOf(element = First.Session)) {}
        val json = koreGraphSpec(
            moduleJson = graphModule,
            graphs = mapOf(
                pair =
                    "Main" to graph,
            ),
        )
        val result = Json
            .parseToJsonElement(string = json)
            .jsonObject
            .getValue(key = "graphs")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = "com.keltam.kore.navigation.MainHost",
            actual = result.getValue(key = "host").jsonPrimitive.content,
        )
        assertEquals(
            expected = "Session",
            actual = result
                .getValue(key = "guards")
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenUnregisteredKeysWithSameName_whenGeneratingSpec_thenRejectsAmbiguity() {
        val graph = object : KoreGraph(guards = listOf(First.Session, Second.Session)) {}
        val error = assertFailsWith<IllegalStateException> {
            koreGraphSpec(
                moduleJson = graphModule,
                graphs = mapOf(
                    pair =
                        "Main" to graph,
                ),
            )
        }
        assertTrue(
            actual = error.message.orEmpty().contains(other = "Distinct navigation keys share the same name: Session"),
        )
    }

    @Test
    fun givenMissingGraphGuard_whenCreatingRegistry_thenRejectsGraph() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                destinations = listOf(
                    element = testDestination<Home>(
                        serialName = "home",
                        graph = ProtectedGraph,
                    ) {},
                ),
            )
        }
        assertTrue(actual = "ProtectedGraph" in error.message.orEmpty())
        assertTrue(actual = "GraphGuard" in error.message.orEmpty())
    }

    private object First {
        object Session : KoreGuardKey
    }

    private object Second {
        object Session : KoreGuardKey
    }
}

private val graphModule = """
    {"id":"app","graphs":[{"name":"Main"}],"viewModels":[],"useCases":[],
     "repositories":[],"dataSources":[],"apis":[],"substates":[]}
""".trimIndent()
