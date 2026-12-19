package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.Modifier
import com.keltam.kore.compiler.KoreNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI

private const val SERIALIZATION = "kotlinx.serialization."

private fun KSAnnotated.serialAnnotation(name: String) = findAnnotation(SERIALIZATION + name)

internal fun KSAnnotated.serialName() = serialAnnotation("SerialName")?.argument("value") as? String

private fun KSAnnotated.hasCustomSerializer(): Boolean {
    val serializer = findAnnotation(KoreNames.SERIALIZABLE)?.argument("with") as? KSType ?: return false
    return serializer.declaration.displayName() != SERIALIZATION + "KSerializer"
}

internal data class PayloadField(
    val name: String,
    val kotlinType: KSType,
    val required: Boolean,
    val description: String,
    val value: PayloadValue,
)

internal data class PayloadValue(
    val type: String? = null,
    val nullable: Boolean = false,
    val items: PayloadValue? = null,
    val mapValue: PayloadValue? = null,
    val enumValues: List<String>? = null,
    val ref: String? = null,
    val variants: Map<String, PayloadValue>? = null,
    val unknownType: String? = null,
    val rules: List<IntentRule> = emptyList(),
) {
    fun needsValidation(objects: Set<String>): Boolean = rules.isNotEmpty() || ref in objects ||
        variants?.values?.any { it.needsValidation(objects) } == true ||
        items?.needsValidation(objects) == true || mapValue?.needsValidation(objects) == true

    fun needsLength(): Boolean =
        rules.any { it.keyword.endsWith("Length") } || items?.needsLength() == true || mapValue?.needsLength() == true

    fun schema(description: String = ""): JsonObject = buildJsonObject {
        type?.let {
            if (nullable) {
                putJsonArray("type") {
                    add(it)
                    add("null")
                }
            } else {
                put("type", it)
            }
        }
        enumValues?.let { entries ->
            putJsonArray("enum") {
                entries.forEach { add(it) }
                if (nullable) {
                    add(JsonNull)
                }
            }
        }
        items?.let { put("items", it.schema()) }
        mapValue?.let { put("additionalProperties", it.schema()) }
        ref?.let {
            val path = "/\$defs/" + it.replace("~", "~0").replace("/", "~1")
            val pointer = URI(null, null, "", path).toASCIIString()
            if (nullable) {
                putJsonArray("anyOf") {
                    add(buildJsonObject { put("\$ref", pointer) })
                    add(buildJsonObject { put("type", "null") })
                }
            } else {
                put("\$ref", pointer)
            }
        }
        variants?.let { branches ->
            if (branches.isEmpty() && !nullable) {
                put("not", buildJsonObject {})
            } else {
                putJsonArray("oneOf") {
                    branches.forEach { (serialName, variant) ->
                        add(
                            buildJsonObject {
                                put("type", "array")
                                put("minItems", 2)
                                put("maxItems", 2)
                                putJsonArray("prefixItems") {
                                    add(buildJsonObject { put("const", serialName) })
                                    add(variant.schema())
                                }
                            },
                        )
                    }
                    if (nullable) {
                        add(buildJsonObject { put("type", "null") })
                    }
                }
            }
        }
        val detail = listOfNotNull(description.takeIf { it.isNotEmpty() }, unknownType?.let { "Tipo Kotlin: $it." })
        if (detail.isNotEmpty()) {
            put("description", detail.joinToString(" "))
        }
        val patterns = rules.filter { it.runtimePattern != null }
        rules.filter { it.runtimePattern == null }.forEach { put(it.keyword, it.value) }
        when (patterns.size) {
            0 -> Unit
            1 -> put("pattern", patterns.single().value)
            else -> putJsonArray("allOf") {
                patterns.forEach { add(buildJsonObject { put("pattern", it.value) }) }
            }
        }
    }
}

internal data class PayloadObject(
    val description: String,
    val fields: List<PayloadField>,
) {
    fun schema(): JsonObject = buildJsonObject {
        put("type", "object")
        if (description.isNotEmpty()) {
            put("description", description)
        }
        putJsonObject("properties") { fields.forEach { put(it.name, it.value.schema(it.description)) } }
        putJsonArray("required") { fields.filter { it.required }.forEach { add(it.name) } }
        put("additionalProperties", false)
    }
}

internal data class IntentPayload(
    val serialName: String,
    val root: PayloadObject,
    val definitions: Map<String, PayloadObject>,
    val files: Set<KSFile>,
) {
    fun schema(): JsonObject = buildJsonObject {
        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
        root.schema().forEach { (key, value) -> put(key, value) }
        if (definitions.isNotEmpty()) {
            putJsonObject("\$defs") {
                definitions.forEach { (name, shape) -> put(name, shape.schema()) }
            }
        }
    }

    fun validatedObjects(): Set<String> {
        val validated = mutableSetOf<String>()
        do {
            val changed = validated.addAll(
                definitions
                    .filterValues { shape ->
                        shape.fields.any { it.value.needsValidation(validated) }
                    }.keys,
            )
        } while (changed)
        return validated
    }
}

/** Resuelve las claves, descripciones y restricciones una vez para el spec y el despacho generado. */
internal class IntentPayloadResolver(
    private val constraints: IntentConstraints,
) {
    private val definitions = linkedMapOf<String, PayloadObject>()
    private val active = mutableMapOf<KSClassDeclaration, String>()
    private val files = mutableSetOf<KSFile>()

    fun resolve(declaration: KSClassDeclaration): IntentPayload {
        val root = shape(declaration, declaration.asStarProjectedType())
        return IntentPayload(declaration.serialName() ?: declaration.displayName(), root, definitions, files)
    }

    private fun shape(
        declaration: KSClassDeclaration,
        owner: KSType,
    ): PayloadObject {
        declaration.containingFile?.let(files::add)
        val serializable = declaration.findAnnotation(KoreNames.SERIALIZABLE) != null
        val parameters = declaration.primaryConstructor?.parameters.orEmpty()
        val properties = declaration.getDeclaredProperties().associateBy { it.simpleName.asString() }
        val constructor = parameters.filter { it.isVal || it.isVar }.associateBy { it.name?.asString().orEmpty() }
        val fields = if (serializable) {
            val inherited = declaration.superTypes
                .mapNotNull {
                    it.resolve().declaration.expandedDeclaration() as? KSClassDeclaration
                }.firstOrNull { parent ->
                    parent.classKind == ClassKind.CLASS && parent.findAnnotation(KoreNames.SERIALIZABLE) != null
                }?.let { parent -> shape(parent, owner).fields }
                .orEmpty()
            val names = constructor.keys.toList() + (properties.keys - constructor.keys).sorted()
            inherited + names.mapNotNull { name ->
                val property = properties[name] ?: return@mapNotNull null
                if (!property.hasBackingField || property.isDelegated() ||
                    property.serialAnnotation("Transient") != null
                ) {
                    return@mapNotNull null
                }
                val required = property.serialAnnotation("Required") != null ||
                    (constructor[name]?.let { !it.hasDefault } ?: (Modifier.LATEINIT in property.modifiers))
                field(property.serialName() ?: name, property.asMemberOf(owner), required, property)
            }
        } else {
            parameters.map {
                val name = it.name?.asString().orEmpty()
                field(name, it.type.resolve(), !it.hasDefault, properties[name])
            }
        }
        return PayloadObject(declaration.description(), fields)
    }

    private fun field(
        name: String,
        type: KSType,
        required: Boolean,
        property: KSPropertyDeclaration?,
    ): PayloadField = PayloadField(
        name,
        type,
        required,
        property?.description().orEmpty(),
        value(type).copy(rules = property?.let(constraints::rules).orEmpty()),
    )

    private fun value(type: KSType): PayloadValue {
        if (type.isError) {
            return PayloadValue(unknownType = typeName(type))
        }
        val alias = type.declaration as? KSTypeAlias
        if (alias != null && alias.typeParameters.isEmpty()) {
            val expanded = alias.type.resolve()
            return value(if (type.isMarkedNullable) expanded.makeNullable() else expanded)
        }

        val declaration = type.declaration.expandedDeclaration()
        declaration.containingFile?.let(files::add)
        val name = declaration.displayName()
        val nullable = type.isMarkedNullable

        fun argument(index: Int) = type.arguments
            .getOrNull(index)
            ?.type
            ?.resolve()
        return when {
            name in integerTypes || name in unsignedTypes -> PayloadValue("integer", nullable)
            name in decimalTypes -> PayloadValue("number", nullable)
            name == "kotlin.String" -> PayloadValue("string", nullable)
            name == "kotlin.Boolean" -> PayloadValue("boolean", nullable)
            name in arrayTypes -> PayloadValue(
                "array",
                nullable,
                items = argument(0)?.let(::value) ?: PayloadValue(),
            )
            name in mapTypes &&
                argument(0)?.let {
                    !it.isMarkedNullable &&
                        it.declaration.expandedDeclaration().displayName() == "kotlin.String"
                } ==
                true ->
                PayloadValue(
                    "object",
                    nullable,
                    mapValue = argument(1)?.let(::value) ?: PayloadValue(),
                )
            declaration is KSClassDeclaration && declaration.hasCustomSerializer() -> PayloadValue(
                unknownType = typeName(type),
            )
            declaration is KSClassDeclaration && declaration.classKind == ClassKind.ENUM_CLASS -> {
                val entries = declaration.declarations
                    .filterIsInstance<KSClassDeclaration>()
                    .filter { it.classKind == ClassKind.ENUM_ENTRY }
                    .map { it.serialName() ?: it.simpleName.asString() }
                    .toList()
                if (entries.isEmpty()) {
                    PayloadValue("string", nullable)
                } else {
                    PayloadValue(
                        "string",
                        nullable,
                        enumValues = entries,
                    )
                }
            }
            declaration is KSClassDeclaration && Modifier.SEALED in declaration.modifiers &&
                declaration.findAnnotation(KoreNames.SERIALIZABLE) != null -> {
                val variants = sealedVariants(declaration).sortedBy { it.displayName() }.associate { variant ->
                    (variant.serialName() ?: variant.displayName()) to value(variant.asStarProjectedType())
                }
                PayloadValue(
                    nullable = nullable,
                    variants = variants,
                )
            }
            declaration is KSClassDeclaration && Modifier.SEALED !in declaration.modifiers &&
                (declaration.classKind == ClassKind.INTERFACE || Modifier.ABSTRACT in declaration.modifiers) -> {
                constraints.warnOpenPolymorphism(declaration)
                PayloadValue(unknownType = typeName(type))
            }
            declaration is KSClassDeclaration &&
                (declaration.isConcreteClass() || declaration.classKind == ClassKind.OBJECT) &&
                Modifier.VALUE !in declaration.modifiers &&
                declaration.findAnnotation(KoreNames.SERIALIZABLE) != null -> {
                val key = typeName(type.makeNotNullable())
                when {
                    active[declaration] == key || key in definitions -> PayloadValue(
                        nullable = nullable,
                        ref = key,
                    )
                    declaration in active -> PayloadValue(unknownType = typeName(type))
                    else -> {
                        active[declaration] = key
                        definitions[key] = shape(declaration, type.makeNotNullable())
                        active.remove(declaration)
                        PayloadValue(
                            nullable = nullable,
                            ref = key,
                        )
                    }
                }
            }
            else -> PayloadValue(unknownType = typeName(type))
        }
    }

    private fun sealedVariants(declaration: KSClassDeclaration): Sequence<KSClassDeclaration> {
        declaration.containingFile?.let(files::add)
        return declaration.getSealedSubclasses().flatMap { child ->
            when {
                Modifier.SEALED in child.modifiers -> sealedVariants(child)
                Modifier.ABSTRACT in child.modifiers || child.classKind == ClassKind.INTERFACE -> {
                    constraints.warnOpenPolymorphism(child)
                    emptySequence()
                }
                else -> sequenceOf(child)
            }
        }
    }

    private companion object {
        val mapTypes = setOf("kotlin.collections.Map", "kotlin.collections.MutableMap")
        val unsignedTypes = setOf("kotlin.UByte", "kotlin.UShort", "kotlin.UInt", "kotlin.ULong")
    }
}
