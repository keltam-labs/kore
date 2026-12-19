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
                listOf(
                    destino<Inicio>(
                        "inicio",
                        graph = ConMarco,
                        shell = null,
                    ) {},
                ),
            )
        }
        assertTrue(error.message.orEmpty().contains("Falta la implementación de Shell"))
    }

    @Test
    fun givenSerialRoutes_whenResolving_thenDistinguishesUnknownTypeFromInvalidJson() {
        val registry = registro()
        assertEquals(KoreNavigationResult.Navigated(Ficha(7)), registry.resolveRoute("ficha", """{"id":7}"""))
        assertEquals(KoreNavigationResult.UnknownRoute, registry.resolveRoute("desconocida", "{"))
        val error = assertIs<KoreNavigationResult.InvalidArguments>(registry.resolveRoute("ficha", "{"))
        assertEquals("", error.violations.single().field)
    }

    @Test
    fun givenConstructorCheck_whenResolvingInvalidRoute_thenReportsInvalidArguments() {
        val result = registro().resolveRoute("ficha", """{"id":-1}""")
        assertIs<KoreNavigationResult.InvalidArguments>(result)
        assertEquals("El id debe ser positivo o cero", result.violations.single().message)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenKeysWithSameSimpleName_whenGeneratingSpec_thenUsesQualifiedNames() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val names = mapOf<KClass<*>, String>(
            Primero.Sesion::class to "Primero.Sesion",
            Segundo.Sesion::class to "Segundo.Sesion",
        )
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph), names)
        val guards = Json
            .parseToJsonElement(json)
            .jsonObject
            .getValue("graphs")
            .jsonArray
            .single()
            .jsonObject
            .getValue("guards")
            .jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(listOf("Primero.Sesion", "Segundo.Sesion"), guards)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenUnregisteredKey_whenGeneratingSpec_thenUsesSimpleNameAndBuiltInHostName() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion)) {}
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        val result = Json
            .parseToJsonElement(json)
            .jsonObject
            .getValue("graphs")
            .jsonArray
            .single()
            .jsonObject
        assertEquals("com.keltam.kore.navigation.MainHost", result.getValue("host").jsonPrimitive.content)
        assertEquals(
            "Sesion",
            result
                .getValue("guards")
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
            koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        }
        assertTrue(error.message.orEmpty().contains("claves de navegación distintas con el mismo nombre: Sesion"))
    }

    @Test
    fun givenMissingGraphGuard_whenCreatingRegistry_thenRejectsGraph() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                listOf(
                    destino<Inicio>(
                        "inicio",
                        graph = Protegido,
                    ) {},
                ),
            )
        }
        assertTrue("Protegido" in error.message.orEmpty())
        assertTrue("Grafo" in error.message.orEmpty())
    }

    private object Primero {
        object Sesion : KoreGuardKey
    }

    private object Segundo {
        object Sesion : KoreGuardKey
    }
}
