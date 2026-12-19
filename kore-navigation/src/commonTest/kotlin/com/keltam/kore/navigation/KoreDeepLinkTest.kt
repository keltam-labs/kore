package com.keltam.kore.navigation

import com.keltam.kore.DestinationKind
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class KoreDeepLinkTest {
    @Test
    fun givenPathAndQuery_whenResolving_thenConvertsTypesAndDecodesUtf8() {
        val result = registry.resolveLink(
            url = "https://ejemplo.test/notes/42?slug=a%2Fb+caf%C3%A9&visible=true&mode=edit#ignorado",
        )

        assertEquals(
            expected = KoreNavigationResult.Navigated(
                route = Note(
                    id = 42,
                    slug = "a/b café",
                    visible = true,
                    mode = Mode.Edit,
                ),
            ),
            actual = result,
        )
    }

    @Test
    fun givenOptionalFields_whenAbsentFromLink_thenAppliesDefaults() {
        assertEquals(
            expected = KoreNavigationResult.Navigated(
                route = Note(
                    id = 7,
                    slug = "a+b",
                ),
            ),
            actual = registry.resolveLink(url = "/notes/7?slug=a%2Bb"),
        )
    }

    @Test
    fun givenRouteArguments_whenGeneratingUrl_thenRoundTripsEscapedPathAndQuery() {
        val destination =
            destination(
                route = Search::class,
                serializer = Search.serializer(),
                name = "search",
                pattern = "search/{term}",
            )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination))
        val route = Search(
            term = "a/b+ñ",
            label = "café & té",
        )
        val observed =
            KoreObservedRoute(
                type = "search",
                arguments = routeJson
                    .encodeToJsonElement(
                        serializer = Search.serializer(),
                        value = route,
                    ).jsonObject,
            )

        val url = registry.urlFor(route = observed)
        assertEquals(
            expected = "/search/a%2Fb%2B%C3%B1?label=caf%C3%A9%20%26%20t%C3%A9",
            actual = url,
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = route),
            actual = registry.resolveLink(url = checkNotNull(value = url)),
        )
    }

    @Test
    fun givenLiteralOverlappingAField_whenGeneratingUrl_thenPublishesOnlyRoundTrips() {
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination(
                    route = Search::class,
                    serializer = Search.serializer(),
                    name = "note",
                    pattern = "notes/{term}",
                ),
                destination(
                    route = NewNote::class,
                    serializer = NewNote.serializer(),
                    name = "new",
                    pattern = "notes/new",
                ),
            ),
        )
        val new =
            KoreObservedRoute(
                type = "new",
                arguments = routeJson
                    .encodeToJsonElement(
                        serializer = NewNote.serializer(),
                        value = NewNote,
                    ).jsonObject,
            )
        val colliding = KoreObservedRoute(
            type = "note",
            arguments = routeJson
                .encodeToJsonElement(
                    serializer = Search.serializer(),
                    value = Search(
                        term = "new",
                        label = "",
                    ),
                ).jsonObject,
        )
        val detail = KoreObservedRoute(
            type = "note",
            arguments = routeJson
                .encodeToJsonElement(
                    serializer = Search.serializer(),
                    value = Search(
                        term = "42",
                        label = "",
                    ),
                ).jsonObject,
        )

        assertEquals(
            expected = "/notes/new",
            actual = registry.urlFor(route = new),
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = NewNote),
            actual = registry.resolveLink(url = "/notes/new"),
        )
        assertNull(actual = registry.urlFor(route = colliding))
        assertEquals(
            expected = "/notes/42",
            actual = registry.urlFor(route = detail),
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(
                route = Search(
                    term = "42",
                    label = "",
                ),
            ),
            actual = registry.resolveLink(url = "/notes/42"),
        )
    }

    @Test
    fun givenArgumentsThatChangeTypeDuringResolution_whenGeneratingUrl_thenReturnsNull() {
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = destination(
                    route = Search::class,
                    serializer = Search.serializer(),
                    name = "search",
                    pattern = "search/{term}",
                ),
            ),
        )
        val observed = KoreObservedRoute(
            type = "search",
            arguments = JsonObject(
                content = mapOf(
                    pair =
                        "term" to JsonPrimitive(value = 42),
                ),
            ),
        )

        assertNull(actual = registry.urlFor(route = observed))
    }

    @Test
    fun givenEquivalentPatterns_whenBuildingRegistry_thenNamesBothPatterns() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(
                destinations = listOf(
                    destination(
                        route = Note::class,
                        serializer = Note.serializer(),
                        name = "note",
                        pattern = "notes/{id}",
                    ),
                    destination(
                        route = Search::class,
                        serializer = Search.serializer(),
                        name = "search",
                        pattern = "notes/{term}",
                    ),
                ),
            )
        }
        assertEquals(
            expected = "Patrones deepLink duplicados: 'notes/{id}' (note), 'notes/{term}' (search)",
            actual = error.message,
        )
    }

    @Test
    fun givenMatchingPath_whenArgumentsAreInvalid_thenReportsInvalidArguments() {
        for (url in listOf(
            "notes/no-numero?slug=test",
            "notes/1?slug=test&visible=yes",
            "notes/1?slug=test&mode=otro",
            "notes/1?slug=%FF",
            "notes/1?slug=a&id=2",
        )) {
            val invalid =
                assertIs<KoreNavigationResult.InvalidArguments>(
                    value = registry.resolveLink(url = url),
                    message = url,
                )
            assertEquals(
                expected = "json",
                actual = invalid.violations.single().rule,
            )
        }
    }

    @Test
    fun givenUnregisteredPath_whenResolving_thenReturnsUnknownLink() {
        assertEquals(
            expected = KoreNavigationResult.UnknownLink,
            actual = registry.resolveLink(url = "/notes/1/more"),
        )
    }

    @Test
    fun givenTrackingParameters_whenResolving_thenIgnoresUnknownKeys() {
        assertEquals(
            expected = KoreNavigationResult.Navigated(
                route = Note(
                    id = 42,
                    slug = "conservar",
                ),
            ),
            actual = registry.resolveLink(url = "/notes/42?utm_source=correo&fbclid=%FF&slug=conservar"),
        )
    }

    @Test
    fun givenObservedDefaults_whenGeneratingUrl_thenOmitsDefaultsAndKeepsRoundTrip() {
        val route = Note(id = 42)
        val observed =
            KoreObservedRoute(
                type = "note",
                arguments = routeJson
                    .encodeToJsonElement(
                        serializer = Note.serializer(),
                        value = route,
                    ).jsonObject,
            )

        assertEquals(
            expected = setOf("id", "slug", "visible", "mode"),
            actual = observed.arguments.keys,
        )
        assertEquals(
            expected = "/notes/42",
            actual = registry.urlFor(route = observed),
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = route),
            actual = registry.resolveLink(url = checkNotNull(value = registry.urlFor(route = observed))),
        )
    }

    @Test
    fun givenCustomScheme_whenResolving_thenKeepsTheHostAsFirstSegment() {
        for (url in listOf("notasapp://notes/42", "notasapp:///notes/42")) {
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Note(id = 42)),
                actual = registry.resolveLink(url = url),
            )
        }
    }

    @Test
    fun givenEmptyOrDotSegment_whenMatchingPlaceholder_thenRejectsIt() {
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = destination(
                    route = Search::class,
                    serializer = Search.serializer(),
                    name = "note",
                    pattern = "notes/{term}",
                ),
            ),
        )
        for (segment in listOf("", ".", "..", "%2e", "%2E%2e")) {
            assertEquals(
                expected = KoreNavigationResult.UnknownLink,
                actual = registry.resolveLink(url = "/notes/$segment"),
            )
        }
    }

    private val routeJson = Json {
        useArrayPolymorphism = true
        encodeDefaults = true
    }
    private val linkJson = Json(from = routeJson) { encodeDefaults = false }

    private val registry =
        KoreDestinationRegistry(
            destinations = listOf(
                element = destination(
                    route = Note::class,
                    serializer = Note.serializer(),
                    name = "note",
                    pattern = "notes/{id}",
                ),
            ),
        )

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> destination(
        route: KClass<T>,
        serializer: KSerializer<T>,
        name: String,
        pattern: String,
    ) = KoreDestination(
        route = route,
        name = name,
        serialName = name,
        graph = Main,
        kind = DestinationKind.Screen,
        description = "",
        viewModel = Unit::class,
        decode = {
            KoreNavigationResult.Navigated(
                route = routeJson.decodeFromString(
                    deserializer = serializer,
                    string = it,
                ),
            )
        },
        install = { _, _, _ -> },
        encodeRoute = {
            routeJson
                .encodeToJsonElement(
                    serializer = serializer,
                    value = it as T,
                ).jsonObject
        },
        deepLink = pattern,
        routeDescriptor = serializer.descriptor,
        encodeLinkArguments = {
            linkJson
                .encodeToJsonElement(
                    serializer = serializer,
                    value = it as T,
                ).jsonObject
        },
    )

    @Serializable
    private data class Note(
        val id: Int,
        val slug: String = "",
        val visible: Boolean = false,
        val mode: Mode = Mode.Read,
    )

    @Serializable
    private enum class Mode {
        Read,

        @SerialName(value = "edit")
        Edit,
    }

    @Serializable
    private data class Search(
        val term: String,
        val label: String = "",
    )

    @Serializable
    private data object NewNote
}
