package com.keltam.kore.spec

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Compact JSON that omits default values and preserves explicit shell overrides. */
public val KoreSpecJson: Json = Json {
    encodeDefaults = false
    explicitNulls = true
}

/** Reads a complete v4 module or app spec. */
public fun decodeKoreSpec(json: String): KoreSpec = KoreSpecJson.decodeFromString(string = json)

/** Writes a complete v4 module or app spec. */
public fun encodeKoreSpec(spec: KoreSpec): String = KoreSpecJson.encodeToString(value = spec)

/** A versioned inventory of the declarations in one module or an entire app. */
@Serializable
public data class KoreSpec(
    public val schemaVersion: Int,
    public val modules: List<ModuleSpec>,
) {
    init {
        require(value = schemaVersion == 4) { "Unsupported schemaVersion: $schemaVersion. Expected 4." }
    }
}

/** Declarations owned by one module, in generator order. */
@Serializable
public data class ModuleSpec(
    public val id: String,
    public val screens: List<ScreenSpec>? = null,
    public val guards: List<GuardSpec>? = null,
    public val shells: List<ShellSpec>? = null,
    public val graphs: List<GraphSpec>? = null,
    public val viewModels: List<ViewModelSpec>,
    public val useCases: List<CallableSpec>,
    public val repositories: List<BindingSpec>,
    public val dataSources: List<BindingSpec>,
    public val apis: List<ApiSpec>,
    public val substates: List<ShapeSpec>,
)

/** A guard key and the class that implements it. */
@Serializable
public data class GuardSpec(
    public val key: String,
    public val implementation: String,
)

/** A shell key and its composable function. */
@Serializable
public data class ShellSpec(
    public val key: String,
    public val function: String,
)

/** Kotlin name and serial name of a route. */
@Serializable
public data class RouteSpec(
    public val name: String,
    public val type: String,
)

/** Destination kinds supported by the spec. */
@Serializable
public enum class ScreenKind {
    Screen,
    Dialog,
    BottomSheet,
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
    public val route: RouteSpec,
    public val graph: String,
    public val kind: ScreenKind,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(mode = EncodeDefault.Mode.NEVER)
    @Serializable(with = ScreenShellSerializer::class)
    public val shell: ScreenShell = ScreenShell.Inherit,
    public val transition: String? = null,
    public val description: String,
    public val viewModel: String,
    public val inputSchema: InputSchema,
    public val deepLink: String? = null,
    public val driver: Boolean = true,
    public val guards: List<String>? = null,
)

/** Navigation defaults supplied by a graph at runtime. */
@Serializable
public data class GraphSpec(
    public val name: String,
    public val host: String? = null,
    public val compactHost: String? = null,
    public val transition: String? = null,
    public val shell: String? = null,
    public val guards: List<String>? = null,
)

/** A ViewModel and its MVI contract. */
@Serializable
public data class ViewModelSpec(
    public val name: String,
    public val dispatchable: Boolean,
    public val description: String,
    public val uiState: ShapeSpec,
    public val intents: List<IntentSpec>,
    public val effects: List<ShapeSpec>,
    public val substates: List<ShapeSpec>,
)

/** A concrete intent variant and the first action that handles it. */
@Serializable
public data class IntentSpec(
    public val name: String,
    public val type: String,
    public val description: String,
    public val inputSchema: InputSchema,
    public val fields: List<IntentFieldSpec>,
    public val action: ActionSpec,
)

/** A JSON Schema document whose properties and local definitions can contain arbitrary schemas. */
@Serializable
public data class InputSchema(
    @SerialName(value = "\$schema")
    public val schema: String,
    public val type: String,
    public val description: String? = null,
    public val properties: JsonObject,
    public val required: List<String>,
    public val additionalProperties: Boolean,
    @SerialName(value = "\$defs")
    public val definitions: JsonObject? = null,
) {
    init {
        require(value = schema == "https://json-schema.org/draft/2020-12/schema")
        require(value = type == "object" && !additionalProperties)
    }
}

/** An action, its declared intent type and its navigation targets and results. */
@Serializable
public data class ActionSpec(
    public val name: String,
    public val handles: String,
    public val driver: Boolean = true,
    public val navigatesTo: List<RouteSpec>,
    public val returnsResult: List<String>,
    public val navigates: Boolean = false,
)

/** A state, effect or substate and its fields. */
@Serializable
public data class ShapeSpec(
    public val name: String,
    public val fields: List<FieldSpec>,
)

/** A Kotlin property or function parameter. */
@Serializable
public data class FieldSpec(
    public val name: String,
    public val type: String,
    public val description: String? = null,
)

/** A serialized intent field and whether callers must supply it. */
@Serializable
public data class IntentFieldSpec(
    public val name: String,
    public val type: String,
    public val required: Boolean,
)

/** The public invoke signature of a use case. */
@Serializable
public data class CallableSpec(
    public val name: String,
    public val params: List<FieldSpec>,
    public val result: String,
)

/** A repository or data source and its registered types. */
@Serializable
public data class BindingSpec(
    public val name: String,
    public val registeredTypes: List<String>,
)

/** A remote data source contract and its optional HTTP client key. */
@Serializable
public data class ApiSpec(
    public val name: String,
    public val client: String? = null,
    public val endpoints: List<EndpointSpec>,
)

/** An HTTP endpoint and its Kotlin signature. */
@Serializable
public data class EndpointSpec(
    public val name: String,
    public val method: String,
    public val path: String,
    public val params: List<FieldSpec>,
    public val result: String,
)
