@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.keltam.kore.spec

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/** Compact JSON that omits default values and preserves explicit shell overrides. */
public val KoreSpecJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = false
    explicitNulls = true
}

/**
 * Lee v4 de forma tolerante para el driver. Ignora claves desconocidas y admite destinos
 * de tipo desconocido y esquemas de entrada ausentes que [encodeKoreSpec] rechaza al escribir.
 */
public fun decodeKoreSpec(json: String): KoreSpec = KoreSpecJson.decodeFromString<KoreSpec>(string = json).also {
    require(value = it.schemaVersion == 4) { "Unsupported schemaVersion: ${it.schemaVersion}. Expected 4." }
}

/**
 * Escribe un documento v4. A diferencia de [decodeKoreSpec], exige tipos de pantalla
 * conocidos, guards sin repetir y un inputSchema para cada pantalla e intent.
 * Valida la cabecera de inputSchema y conserva sin interpretar las propiedades y definiciones.
 *
 * @throws IllegalArgumentException si el modelo incumple estas condiciones o la versión no es 4.
 */
public fun encodeKoreSpec(spec: KoreSpec): String {
    require(value = spec.schemaVersion == 4) { "Unsupported schemaVersion: ${spec.schemaVersion}. Expected 4." }
    for ((index, module) in spec.modules.withIndex()) {
        val location = "Module ${module.id.ifEmpty { "[$index]" }}"
        for ((position, screen) in module.screens.orEmpty().withIndex()) {
            val destination = "$location, screen ${screen.route.name.ifEmpty { "[$position]" }}"
            require(value = screen.kind != ScreenKind.Unknown) { "$destination: unknown screen kind." }
            validateInputSchema(
                schema = screen.inputSchema,
                location = destination,
            )
            val guards = screen.guards.orEmpty()
            require(value = guards.size == guards.toSet().size) { "$destination: duplicate guards." }
        }
        for ((position, model) in module.viewModels.withIndex()) {
            for ((variant, intent) in model.intents.withIndex()) {
                val owner = model.name.ifEmpty { "[$position]" }
                val name = intent.name.ifEmpty { "[$variant]" }
                validateInputSchema(
                    schema = intent.inputSchema,
                    location = "$location, ViewModel $owner, intent $name",
                )
            }
        }
    }
    return KoreSpecJson.encodeToString(value = spec)
}

private object StrictBooleanSerializer : KSerializer<Boolean?> by Boolean.serializer().nullable {
    override fun deserialize(decoder: Decoder): Boolean? =
        when (JsonElement.serializer().deserialize(decoder = decoder)) {
            JsonPrimitive(value = true) -> true
            JsonPrimitive(value = false) -> false
            else -> null
        }
}

private object InputSchemaSerializer : KSerializer<JsonObject> by JsonObject.serializer() {
    override fun serialize(
        encoder: Encoder,
        value: JsonObject,
    ) {
        JsonObject.serializer().serialize(
            encoder = encoder,
            value = value.withExactNumbers(),
        )
    }

    // JsonPrimitive puede pasar por Double al serializar. Solo emitimos sin comillas números JSON válidos.
    private val number = Regex(pattern = """-?(?:0|[1-9][0-9]*)(?:[.][0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    private fun JsonObject.withExactNumbers(): JsonObject =
        JsonObject(content = mapValues { it.value.withExactNumbers() })

    private fun JsonElement.withExactNumbers(): JsonElement = when (this) {
        is JsonObject -> withExactNumbers()
        is JsonArray -> JsonArray(content = map { it.withExactNumbers() })
        is JsonPrimitive -> if (!isString && number.matches(input = content)) {
            JsonUnquotedLiteral(value = content)
        } else {
            this
        }
    }
}

private val inputSchemaKeys = setOf(
    "\$schema",
    "type",
    "description",
    "properties",
    "required",
    "additionalProperties",
    "\$defs",
)

private fun validateInputSchema(
    schema: JsonObject?,
    location: String,
) {
    requireNotNull(value = schema) { "$location: missing inputSchema." }
    val required = schema["required"]
    require(
        value = schema["\$schema"] == JsonPrimitive(value = "https://json-schema.org/draft/2020-12/schema") &&
            schema["type"] == JsonPrimitive(value = "object") && schema["properties"] is JsonObject &&
            required is JsonArray && required.all { it is JsonPrimitive && it.isString } &&
            schema["additionalProperties"] == JsonPrimitive(value = false) &&
            ("description" !in schema || (schema["description"] as? JsonPrimitive)?.isString == true) &&
            ("\$defs" !in schema || schema["\$defs"] is JsonObject) && schema.keys.all { it in inputSchemaKeys },
    ) { "$location: invalid inputSchema." }
}

/** A versioned inventory of the declarations in one module or an entire app. */
@Serializable
public data class KoreSpec(
    public val schemaVersion: Int,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val modules: List<ModuleSpec> = emptyList(),
)

/** Declarations owned by one module, in generator order. */
@Serializable
public data class ModuleSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val id: String = "",
    public val screens: List<ScreenSpec>? = null,
    public val guards: List<GuardSpec>? = null,
    public val shells: List<ShellSpec>? = null,
    public val graphs: List<GraphSpec>? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val viewModels: List<ViewModelSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val useCases: List<CallableSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val repositories: List<BindingSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val dataSources: List<BindingSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val apis: List<ApiSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val substates: List<ShapeSpec> = emptyList(),
)

/** A guard key and the class that implements it. */
@Serializable
public data class GuardSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val key: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val implementation: String = "",
)

/** A shell key and its composable function. */
@Serializable
public data class ShellSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val key: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val function: String = "",
)

/** Kotlin name and serial name of a route. */
@Serializable
public data class RouteSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val type: String = "",
)

/**
 * Los generadores históricos emiten Screen, Dialog y BottomSheet. Con coerceInputValues,
 * [KoreSpecJson] usa [Unknown] para valores nuevos o ausentes. Solo [Screen] admite
 * transiciones. El ensamblado conserva el texto original del destino.
 */
@Serializable
public enum class ScreenKind {
    Screen,
    Dialog,
    BottomSheet,
    Unknown,
}

/** A missing key inherits the graph shell. An explicit null disables it. */
public sealed interface ScreenShell {
    /** Use the graph shell. */
    public data object Inherit : ScreenShell

    /** Use [key], or disable the graph shell when [key] is null. */
    public data class Override(
        public val key: String?,
    ) : ScreenShell
}

private object ScreenShellSerializer : KSerializer<ScreenShell> {
    private val key = String.serializer().nullable

    override val descriptor: SerialDescriptor = key.descriptor

    override fun deserialize(decoder: Decoder): ScreenShell =
        ScreenShell.Override(key = key.deserialize(decoder = decoder))

    override fun serialize(
        encoder: Encoder,
        value: ScreenShell,
    ) {
        key.serialize(
            encoder = encoder,
            value = (value as ScreenShell.Override).key,
        )
    }
}

/** A destination and the input schema for its route arguments. */
@Serializable
public data class ScreenSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val route: RouteSpec = RouteSpec(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val graph: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val kind: ScreenKind = ScreenKind.Unknown,
    @EncodeDefault(mode = EncodeDefault.Mode.NEVER)
    @Serializable(with = ScreenShellSerializer::class)
    public val shell: ScreenShell = ScreenShell.Inherit,
    public val transition: String? = null,
    public val guards: List<String>? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val description: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val viewModel: String = "",
    @Serializable(with = InputSchemaSerializer::class)
    public val inputSchema: JsonObject? = null,
    public val deepLink: String? = null,
    @Serializable(with = StrictBooleanSerializer::class)
    public val driver: Boolean? = null,
)

/** Navigation defaults supplied by a graph at runtime. */
@Serializable
public data class GraphSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    public val host: String? = null,
    public val compactHost: String? = null,
    public val transition: String? = null,
    public val shell: String? = null,
    public val guards: List<String>? = null,
)

/** A ViewModel and its MVI contract. */
@Serializable
public data class ViewModelSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @Serializable(with = StrictBooleanSerializer::class)
    public val dispatchable: Boolean? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val description: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val uiState: ShapeSpec = ShapeSpec(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val intents: List<IntentSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val effects: List<ShapeSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val substates: List<ShapeSpec> = emptyList(),
)

/** A concrete intent variant and the first action that handles it. */
@Serializable
public data class IntentSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val type: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val description: String = "",
    @Serializable(with = InputSchemaSerializer::class)
    public val inputSchema: JsonObject? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val fields: List<IntentFieldSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val action: ActionSpec = ActionSpec(),
)

/** An action, its declared intent type and its navigation targets and results. */
@Serializable
public data class ActionSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val handles: String = "",
    @Serializable(with = StrictBooleanSerializer::class)
    public val driver: Boolean? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val navigatesTo: List<RouteSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val returnsResult: List<String> = emptyList(),
    @Serializable(with = StrictBooleanSerializer::class)
    public val navigates: Boolean? = null,
)

/** A state, effect or substate and its fields. */
@Serializable
public data class ShapeSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val fields: List<FieldSpec> = emptyList(),
)

/** A Kotlin property or function parameter. */
@Serializable
public data class FieldSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val type: String = "",
    public val description: String? = null,
)

/** A serialized intent field and whether callers must supply it. */
@Serializable
public data class IntentFieldSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val type: String = "",
    @Serializable(with = StrictBooleanSerializer::class)
    public val required: Boolean? = null,
)

/** The public invoke signature of a use case. */
@Serializable
public data class CallableSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val params: List<FieldSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val result: String = "",
)

/** A repository or data source and its registered types. */
@Serializable
public data class BindingSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val registeredTypes: List<String> = emptyList(),
)

/** A remote data source contract and its optional HTTP client key. */
@Serializable
public data class ApiSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    public val client: String? = null,
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val endpoints: List<EndpointSpec> = emptyList(),
)

/** An HTTP endpoint and its Kotlin signature. */
@Serializable
public data class EndpointSpec(
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val name: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val method: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val path: String = "",
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val params: List<FieldSpec> = emptyList(),
    @EncodeDefault(mode = EncodeDefault.Mode.ALWAYS)
    public val result: String = "",
)
