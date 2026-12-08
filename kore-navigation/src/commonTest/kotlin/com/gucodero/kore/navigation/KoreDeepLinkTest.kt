package com.gucodero.kore.navigation

import com.gucodero.kore.DestinationKind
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
        val result = registry.resolveLink("demo://ejemplo.test/notes/42?slug=a%2Fb+caf%C3%A9&visible=true&mode=edit#ignorado")

        assertEquals(KoreNavigationResult.Navigated(Note(42, "a/b café", true, Mode.Edit)), result)
    }

    @Test
    fun givenOptionalFields_whenAbsentFromLink_thenAppliesDefaults() {
        assertEquals(KoreNavigationResult.Navigated(Note(7, "a+b")), registry.resolveLink("/notes/7?slug=a%2Bb"))
    }

    @Test
    fun givenRouteArguments_whenGeneratingUrl_thenRoundTripsEscapedPathAndQuery() {
        val destination = destination(Search::class, Search.serializer(), "search", "search/{term}")
        val registry = KoreDestinationRegistry(listOf(destination))
        val route = Search("a/b+ñ", "café & té")
        val observed = KoreObservedRoute("search", Json.encodeToJsonElement(Search.serializer(), route).jsonObject)

        val url = registry.urlFor(observed)
        assertEquals("/search/a%2Fb%2B%C3%B1?label=caf%C3%A9%20%26%20t%C3%A9", url)
        assertEquals(KoreNavigationResult.Navigated(route), registry.resolveLink(checkNotNull(url)))
    }

    @Test
    fun givenLiteralOverlappingAField_whenGeneratingUrl_thenPublishesOnlyRoundTrips() {
        val registry = KoreDestinationRegistry(listOf(
            destination(Search::class, Search.serializer(), "note", "notes/{term}"),
            destination(NewNote::class, NewNote.serializer(), "new", "notes/new"),
        ))
        val new = KoreObservedRoute("new", Json.encodeToJsonElement(NewNote.serializer(), NewNote).jsonObject)
        val colliding = KoreObservedRoute(
            "note", Json.encodeToJsonElement(Search.serializer(), Search("new", "")).jsonObject,
        )
        val detail = KoreObservedRoute(
            "note", Json.encodeToJsonElement(Search.serializer(), Search("42", "")).jsonObject,
        )

        assertEquals("/notes/new", registry.urlFor(new))
        assertEquals(KoreNavigationResult.Navigated(NewNote), registry.resolveLink("/notes/new"))
        assertNull(registry.urlFor(colliding))
        assertEquals("/notes/42", registry.urlFor(detail))
        assertEquals(KoreNavigationResult.Navigated(Search("42", "")), registry.resolveLink("/notes/42"))
    }

    @Test
    fun givenArgumentsThatChangeTypeDuringResolution_whenGeneratingUrl_thenReturnsNull() {
        val registry = KoreDestinationRegistry(listOf(
            destination(Search::class, Search.serializer(), "search", "search/{term}"),
        ))
        val observed = KoreObservedRoute("search", JsonObject(mapOf("term" to JsonPrimitive(42))))

        assertNull(registry.urlFor(observed))
    }

    @Test
    fun givenEquivalentPatterns_whenBuildingRegistry_thenNamesBothPatterns() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(listOf(
                destination(Note::class, Note.serializer(), "note", "notes/{id}"),
                destination(Search::class, Search.serializer(), "search", "notes/{term}"),
            ))
        }
        assertEquals("Patrones deepLink duplicados: 'notes/{id}' (note), 'notes/{term}' (search)", error.message)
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
            val invalid = assertIs<KoreNavigationResult.InvalidArguments>(registry.resolveLink(url), url)
            assertEquals("json", invalid.violations.single().rule)
        }
    }

    @Test
    fun givenUnregisteredPath_whenResolving_thenReturnsUnknownLink() {
        assertEquals(KoreNavigationResult.UnknownLink, registry.resolveLink("/notes/1/more"))
    }

    private val registry = KoreDestinationRegistry(listOf(destination(Note::class, Note.serializer(), "note", "notes/{id}")))

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> destination(
        route: KClass<T>,
        serializer: KSerializer<T>,
        name: String,
        pattern: String,
    ) = KoreDestination(
        route, name, name, Main, DestinationKind.Screen, "", Unit::class,
        decode = { KoreNavigationResult.Navigated(Json.decodeFromString(serializer, it)) },
        install = { _, _, _ -> },
        encodeRoute = { Json.encodeToJsonElement(serializer, it as T).jsonObject },
        deepLink = pattern,
        routeDescriptor = serializer.descriptor,
    )

    @Serializable
    private data class Note(val id: Int, val slug: String = "", val visible: Boolean = false, val mode: Mode = Mode.Read)

    @Serializable
    private enum class Mode { Read, @SerialName("edit") Edit }

    @Serializable
    private data class Search(val term: String, val label: String = "")

    @Serializable
    private data object NewNote
}
