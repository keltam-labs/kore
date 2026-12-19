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
    fun cerrarKoin() = cerrarNavegacion()

    @Test
    fun givenNoShellScreen_whenGraphShellIsMissing_thenRegistryRejectsGraph() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                destinations = listOf(
                    element = destino<Inicio>(
                        serialName = "inicio",
                        graph = ConMarco,
                        shell = null,
                    ) {},
                ),
            )
        }
        assertTrue(actual = error.message.orEmpty().contains(other = "Falta la implementación de Shell"))
    }

    @Test
    fun givenSerialRoutes_whenResolving_thenDistinguishesUnknownTypeFromInvalidJson() {
        val registry = registro()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Ficha(id = 7)),
            actual = registry.resolveRoute(
                type = "ficha",
                json = """{"id":7}""",
            ),
        )
        assertEquals(
            expected = KoreNavigationResult.UnknownRoute,
            actual = registry.resolveRoute(
                type = "desconocida",
                json = "{",
            ),
        )
        val error =
            assertIs<KoreNavigationResult.InvalidArguments>(
                value = registry.resolveRoute(
                    type = "ficha",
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
        val result = registro().resolveRoute(
            type = "ficha",
            json = """{"id":-1}""",
        )
        assertIs<KoreNavigationResult.InvalidArguments>(value = result)
        assertEquals(
            expected = "El id debe ser positivo o cero",
            actual = result.violations.single().message,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenKeysWithSameSimpleName_whenGeneratingSpec_thenUsesQualifiedNames() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val names = mapOf<KClass<*>, String>(
            Primero.Sesion::class to "Primero.Sesion",
            Segundo.Sesion::class to "Segundo.Sesion",
        )
        val json = koreGraphSpec(
            moduleJson = """{"graphs":[{"name":"Principal"}]}""",
            graphs = mapOf(
                pair =
                    "Principal" to graph,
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
            expected = listOf("Primero.Sesion", "Segundo.Sesion"),
            actual = guards,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenUnregisteredKey_whenGeneratingSpec_thenUsesSimpleNameAndBuiltInHostName() {
        val graph = object : KoreGraph(guards = listOf(element = Primero.Sesion)) {}
        val json = koreGraphSpec(
            moduleJson = """{"graphs":[{"name":"Principal"}]}""",
            graphs = mapOf(
                pair =
                    "Principal" to graph,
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
            expected = "Sesion",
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
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val error = assertFailsWith<IllegalStateException> {
            koreGraphSpec(
                moduleJson = """{"graphs":[{"name":"Principal"}]}""",
                graphs = mapOf(
                    pair =
                        "Principal" to graph,
                ),
            )
        }
        assertTrue(
            actual = error.message.orEmpty().contains(
                other = "claves de navegación distintas con el mismo nombre: Sesion",
            ),
        )
    }

    @Test
    fun givenMissingGraphGuard_whenCreatingRegistry_thenRejectsGraph() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                destinations = listOf(
                    element = destino<Inicio>(
                        serialName = "inicio",
                        graph = Protegido,
                    ) {},
                ),
            )
        }
        assertTrue(actual = "Protegido" in error.message.orEmpty())
        assertTrue(actual = "Grafo" in error.message.orEmpty())
    }

    private object Primero {
        object Sesion : KoreGuardKey
    }

    private object Segundo {
        object Sesion : KoreGuardKey
    }
}
