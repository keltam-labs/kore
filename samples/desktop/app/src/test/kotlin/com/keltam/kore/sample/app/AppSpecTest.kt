package com.keltam.kore.sample.app

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreIntentDecodingException
import com.keltam.kore.KoreIntentValidationException
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.sample.notes.NotesViewModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.compose.viewmodel.koinViewModel
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AppSpecTest {
    @AfterTest
    fun tearDown() = stopApp()

    @Test
    fun givenDesktopSpec_whenReadingTypes_thenPreservesSerializedNames() {
        // Sin @SerialName, IntentPayloadResolver y ViewModelResolver usan displayName().
        // No traducir los paquetes, rutas ni variantes de abajo. UpdateDraft ya usa "update-draft".
        // En los escenarios del tutorial se conservan tutorial.tasks.{TasksRoute,RefreshRoute}
        // y los nombres de TasksIntent (Init, Draft, Add, Edit, Save, AskDelete, Delete, Reload,
        // OpenRefresh, ReloadFromSignal) y RefreshIntent (Request, Back) de las grabaciones.
        val spec = Json.parseToJsonElement(string = koreSpec).jsonObject
        val modules = spec.getValue(key = "modules").jsonArray
        val screens = modules.flatMap { it.jsonObject.getValue(key = "screens").jsonArray }
        val intents = modules
            .flatMap { it.jsonObject.getValue(key = "viewModels").jsonArray }
            .filter {
                it.jsonObject
                    .getValue(key = "name")
                    .jsonPrimitive.content
                    .startsWith(prefix = "com.keltam.kore.sample.")
            }.flatMap { it.jsonObject.getValue(key = "intents").jsonArray }
        val notes = "com.keltam.kore.sample.notes"
        val about = "com.keltam.kore.sample.about"
        val app = "com.keltam.kore.sample.app"
        val routes = setOf(
            "$notes.NotesRoute",
            "$notes.NotesHelpRoute",
            "$notes.AboutRoute",
            "$notes.ServerInfoRoute",
        )

        fun routeType(route: JsonObject): String {
            val type = route.getValue(key = "type").jsonPrimitive.content
            assertEquals(
                expected = route.getValue(key = "name").jsonPrimitive.content,
                actual = type,
            )
            return type
        }

        assertEquals(
            expected = listOf("Screen", "Dialog", "BottomSheet"),
            actual = DestinationKind.entries.map { it.name },
        )
        assertEquals(
            expected = routes,
            actual = screens
                .map {
                    assertEquals(
                        expected = "Screen",
                        actual = it.jsonObject
                            .getValue(key = "kind")
                            .jsonPrimitive.content,
                    )
                    routeType(route = it.jsonObject.getValue(key = "route").jsonObject)
                }.toSet(),
        )
        val destinations = intents.flatMap {
            it.jsonObject
                .getValue(key = "action")
                .jsonObject
                .getValue(key = "navigatesTo")
                .jsonArray
        }
        assertEquals(
            expected = routes,
            actual = destinations.map { routeType(route = it.jsonObject) }.toSet(),
        )
        assertEquals(
            expected = setOf(
                "$notes.NotesUiIntent.Initialization",
                "$notes.NotesUiIntent.Reload",
                "update-draft",
                "$notes.NotesUiIntent.Add",
                "$notes.NotesUiIntent.UpdateFilter",
                "$notes.NotesUiIntent.ShowDetail",
                "$notes.NotesUiIntent.RequestDelete",
                "$notes.NotesUiIntent.ConfirmDelete",
                "$notes.NotesUiIntent.OpenHelp",
                "$notes.NotesUiIntent.OpenAbout",
                "$notes.NotesHelpUiIntent.Back",
                "$about.AboutUiIntent.Initialization",
                "$about.AboutUiIntent.ResetNotes",
                "$about.AboutUiIntent.Back",
                "$about.AboutUiIntent.OpenServerInfo",
                "$about.AboutUiIntent.ServerInfoRead",
                "$about.ServerInfoUiIntent.Back",
                "$about.ServerInfoUiIntent.ConfirmServerInfo",
                "$app.NotesMenuIntent.OpenNotes",
                "$app.NotesMenuIntent.OpenAbout",
            ),
            actual = intents
                .map {
                    it.jsonObject
                        .getValue(key = "type")
                        .jsonPrimitive.content
                }.toSet(),
        )
    }

    @Test
    fun givenNotesSpec_whenDispatchingSerializedIntents_thenValidatesSchemasAndUpdatesEntry() = runComposeUiTest {
        startApp()
        val spec = Json.parseToJsonElement(string = koreSpec).jsonObject
        val notesModel = spec
            .getValue(key = "modules")
            .jsonArray
            .flatMap { it.jsonObject.getValue(key = "viewModels").jsonArray }
            .map { it.jsonObject }
            .single { it.getValue(key = "name").jsonPrimitive.content == "com.keltam.kore.sample.notes.NotesViewModel" }
        assertEquals(
            expected = true,
            actual = notesModel.getValue(key = "dispatchable").jsonPrimitive.boolean,
        )
        val stateFields = notesModel
            .getValue(key = "uiState")
            .jsonObject
            .getValue(key = "fields")
            .jsonArray
            .map {
                it.jsonObject
                    .getValue(key = "name")
                    .jsonPrimitive.content
            }
        assertTrue(actual = "visibleNotes" !in stateFields)
        val intents = notesModel.getValue(key = "intents").jsonArray.map { it.jsonObject }

        fun intentNamed(name: String) = intents.single {
            it
                .getValue(key = "name")
                .jsonPrimitive.content
                .endsWith(suffix = ".$name")
        }

        fun typeOf(intent: String): String = intentNamed(name = intent).getValue(key = "type").jsonPrimitive.content

        val schema = Json
            .parseToJsonElement(string = File(System.getProperty("kore.spec.schema")).readText())
            .jsonObject
        val schemaDefinition = schema
            .getValue(key = "\$defs")
            .jsonObject
            .getValue(key = "inputSchema")
            .jsonObject
        intents.forEach {
            validateInputSchema(
                definition = schemaDefinition,
                value = it.getValue(key = "inputSchema").jsonObject,
            )
        }
        val draftSchema = intentNamed(name = "UpdateDraft").getValue(key = "inputSchema").jsonObject
        val text = draftSchema
            .getValue(key = "properties")
            .jsonObject
            .getValue(key = "text")
            .jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "Texto de la nueva nota"),
            actual = text["description"],
        )
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = text["minLength"],
        )
        assertEquals(
            expected = JsonPrimitive(value = 500),
            actual = text["maxLength"],
        )
        val detailSchema = intentNamed(name = "ShowDetail").getValue(key = "inputSchema").jsonObject
        val noteRef = detailSchema
            .getValue(key = "properties")
            .jsonObject
            .getValue(key = "note")
            .jsonObject
            .getValue(key = "\$ref")
            .jsonPrimitive.content
        val note = detailSchema
            .getValue(key = "\$defs")
            .jsonObject
            .getValue(key = noteRef.removePrefix(prefix = "#/\$defs/"))
            .jsonObject
        val noteFields = note.getValue(key = "properties").jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "integer"),
            actual = noteFields.getValue(key = "id").jsonObject["type"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "string"),
            actual = noteFields.getValue(key = "text").jsonObject["type"],
        )

        val errors = mutableListOf<Throwable>()
        runOnUiThread { UncaughtIntentErrors.install { errors += it } }
        lateinit var bridgeViewModel: KoreViewModel<*, *, *>
        setContent {
            val navController = rememberNavController()
            App(navController = navController)
            navController.currentBackStackEntryAsState().value?.let { entry ->
                // El puente comparte el ViewModel del destino.
                val viewModel = koinViewModel<NotesViewModel>(viewModelStoreOwner = entry)
                SideEffect { bridgeViewModel = viewModel }
            }
        }
        awaitText(text = "Comprar pan")

        bridgeViewModel.dispatch(
            type = typeOf(intent = "UpdateDraft"),
            json = """{"text":"Nota vía spec"}""",
        )
        awaitText(text = "Nota vía spec")
        bridgeViewModel.dispatch(
            type = typeOf(intent = "Add"),
            json = """{"text":"Nota vía spec"}""",
        )
        awaitText(text = "Nota agregada: Nota vía spec")

        bridgeViewModel.dispatch(
            type = "desconocido",
            json = "{}",
        )
        bridgeViewModel.dispatch(
            type = typeOf(intent = "UpdateDraft"),
            json = "{",
        )
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 2 } }
        runOnUiThread {
            val types = errors.map { assertIs<KoreIntentDecodingException>(value = it).type }.toSet()
            assertEquals(
                expected = setOf("desconocido", "update-draft"),
                actual = types,
            )
            errors.clear()
        }

        bridgeViewModel.dispatch(
            type = typeOf(intent = "UpdateDraft"),
            json = """{"text":"   "}""",
        )
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 1 } }
        runOnUiThread {
            val failure = assertIs<KoreIntentValidationException>(value = errors.single())
            assertEquals(
                expected = "update-draft",
                actual = failure.type,
            )
            val violation = failure.violations.single()
            assertEquals(
                expected = "/text",
                actual = violation.field,
            )
            assertEquals(
                expected = "notBlank",
                actual = violation.rule,
            )
            assertEquals(
                expected = "",
                actual = (bridgeViewModel as NotesViewModel).uiState.draft,
            )
        }
    }

    /** Comprueba la forma de cada inputSchema contra su definición en el esquema del Kore spec. */
    private fun validateInputSchema(
        definition: JsonObject,
        value: JsonObject,
    ) {
        val properties = definition.getValue(key = "properties").jsonObject
        definition
            .getValue(key = "required")
            .jsonArray
            .forEach { assertTrue(actual = it.jsonPrimitive.content in value) }
        assertEquals(
            expected = emptySet(),
            actual = value.keys - properties.keys,
        )
        value.forEach { (name, item) ->
            val rule = properties.getValue(key = name).jsonObject
            rule["const"]?.let {
                assertEquals(
                    expected = it,
                    actual = item,
                    message = name,
                )
            }
            when (val type = rule["type"]?.jsonPrimitive?.content) {
                null -> Unit
                "object" -> assertIs<JsonObject>(
                    value = item,
                    message = name,
                )
                "string" -> assertTrue(
                    actual = item is JsonPrimitive && item.isString,
                    message = name,
                )
                "array" -> {
                    assertEquals(
                        expected = JsonPrimitive(value = "string"),
                        actual = rule.getValue(key = "items").jsonObject["type"],
                    )
                    assertIs<JsonArray>(
                        value = item,
                        message = name,
                    ).forEach {
                        assertTrue(
                            actual =
                                it is JsonPrimitive && it.isString,
                            message = name,
                        )
                    }
                }
                else -> error(message = "Tipo inesperado en el esquema del spec: $type")
            }
        }
    }
}
