package com.keltam.kore.sample.app

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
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
    fun givenNotesSpec_whenDispatchingSerializedIntents_thenValidatesSchemasAndUpdatesEntry() = runComposeUiTest {
        startApp()
        val spec = Json.parseToJsonElement(koreSpec).jsonObject
        val notesModel = spec
            .getValue("modules")
            .jsonArray
            .flatMap { it.jsonObject.getValue("viewModels").jsonArray }
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "com.keltam.kore.sample.notes.NotesViewModel" }
        assertEquals(true, notesModel.getValue("dispatchable").jsonPrimitive.boolean)
        val stateFields = notesModel
            .getValue("uiState")
            .jsonObject
            .getValue("fields")
            .jsonArray
            .map {
                it.jsonObject
                    .getValue("name")
                    .jsonPrimitive.content
            }
        assertTrue("visibleNotes" !in stateFields)
        val intents = notesModel.getValue("intents").jsonArray.map { it.jsonObject }

        fun intentNamed(name: String) = intents.single {
            it
                .getValue("name")
                .jsonPrimitive.content
                .endsWith(".$name")
        }

        fun typeOf(intent: String): String = intentNamed(intent).getValue("type").jsonPrimitive.content

        val schema = Json.parseToJsonElement(File(System.getProperty("kore.spec.schema")).readText()).jsonObject
        val schemaDefinition = schema
            .getValue("\$defs")
            .jsonObject
            .getValue("inputSchema")
            .jsonObject
        intents.forEach { validateInputSchema(schemaDefinition, it.getValue("inputSchema").jsonObject) }
        val draftSchema = intentNamed("UpdateDraft").getValue("inputSchema").jsonObject
        val text = draftSchema
            .getValue("properties")
            .jsonObject
            .getValue("text")
            .jsonObject
        assertEquals(JsonPrimitive("Texto de la nueva nota"), text["description"])
        assertEquals(JsonPrimitive(1), text["minLength"])
        assertEquals(JsonPrimitive(500), text["maxLength"])
        val detailSchema = intentNamed("ShowDetail").getValue("inputSchema").jsonObject
        val noteRef = detailSchema
            .getValue("properties")
            .jsonObject
            .getValue("note")
            .jsonObject
            .getValue("\$ref")
            .jsonPrimitive.content
        val note = detailSchema
            .getValue("\$defs")
            .jsonObject
            .getValue(noteRef.removePrefix("#/\$defs/"))
            .jsonObject
        val noteFields = note.getValue("properties").jsonObject
        assertEquals(JsonPrimitive("integer"), noteFields.getValue("id").jsonObject["type"])
        assertEquals(JsonPrimitive("string"), noteFields.getValue("text").jsonObject["type"])

        val errors = mutableListOf<Throwable>()
        runOnUiThread { UncaughtIntentErrors.install { errors += it } }
        lateinit var bridgeViewModel: KoreViewModel<*, *, *>
        setContent {
            val navController = rememberNavController()
            App(navController)
            navController.currentBackStackEntryAsState().value?.let { entry ->
                // El puente comparte el ViewModel del destino.
                val viewModel = koinViewModel<NotesViewModel>(viewModelStoreOwner = entry)
                SideEffect { bridgeViewModel = viewModel }
            }
        }
        awaitText("Comprar pan")

        bridgeViewModel.dispatch(typeOf("UpdateDraft"), """{"text":"Nota vía spec"}""")
        awaitText("Nota vía spec")
        bridgeViewModel.dispatch(typeOf("Add"), """{"text":"Nota vía spec"}""")
        awaitText("Nota agregada: Nota vía spec")

        bridgeViewModel.dispatch("desconocido", "{}")
        bridgeViewModel.dispatch(typeOf("UpdateDraft"), "{")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 2 } }
        runOnUiThread {
            val types = errors.map { assertIs<KoreIntentDecodingException>(it).type }.toSet()
            assertEquals(setOf("desconocido", "update-draft"), types)
            errors.clear()
        }

        bridgeViewModel.dispatch(typeOf("UpdateDraft"), """{"text":"   "}""")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 1 } }
        runOnUiThread {
            val failure = assertIs<KoreIntentValidationException>(errors.single())
            assertEquals("update-draft", failure.type)
            val violation = failure.violations.single()
            assertEquals("/text", violation.field)
            assertEquals("notBlank", violation.rule)
            assertEquals("", (bridgeViewModel as NotesViewModel).uiState.draft)
        }
    }

    /** Comprueba la forma de cada inputSchema contra su definición en el esquema del Kore spec. */
    private fun validateInputSchema(
        definition: JsonObject,
        value: JsonObject,
    ) {
        val properties = definition.getValue("properties").jsonObject
        definition.getValue("required").jsonArray.forEach { assertTrue(it.jsonPrimitive.content in value) }
        assertEquals(emptySet(), value.keys - properties.keys)
        value.forEach { (name, item) ->
            val rule = properties.getValue(name).jsonObject
            rule["const"]?.let { assertEquals(it, item, name) }
            when (val type = rule["type"]?.jsonPrimitive?.content) {
                null -> Unit
                "object" -> assertIs<JsonObject>(item, name)
                "string" -> assertTrue(item is JsonPrimitive && item.isString, name)
                "array" -> {
                    assertEquals(JsonPrimitive("string"), rule.getValue("items").jsonObject["type"])
                    assertIs<JsonArray>(item, name).forEach { assertTrue(it is JsonPrimitive && it.isString, name) }
                }
                else -> error("Tipo inesperado en el esquema del spec: $type")
            }
        }
    }
}
