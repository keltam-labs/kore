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

private fun KSAnnotated.serialAnnotation(name: String) = findAnnotation(fqn = SERIALIZATION + name)

internal fun KSAnnotated.serialName() = serialAnnotation(name = "SerialName")?.argument(name = "value") as? String

private fun KSAnnotated.hasCustomSerializer(): Boolean {
    val serializer = findAnnotation(fqn = KoreNames.SERIALIZABLE)?.argument(name = "with") as? KSType ?: return false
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
        variants?.values?.any { it.needsValidation(objects = objects) } == true ||
        items?.needsValidation(objects = objects) == true || mapValue?.needsValidation(objects = objects) == true

    fun needsLength(): Boolean = rules.any { it.keyword.endsWith(suffix = "Length") } || items?.needsLength() == true ||
        mapValue?.needsLength() == true

    fun schema(description: String = ""): JsonObject = buildJsonObject {
        type?.let {
            if (nullable) {
                putJsonArray(key = "type") {
                    add(value = it)
                    add(value = "null")
                }
            } else {
                put(
                    key = "type",
                    value = it,
                )
            }
        }
        enumValues?.let { entries ->
            putJsonArray(key = "enum") {
                entries.forEach { add(value = it) }
                if (nullable) {
                    add(element = JsonNull)
                }
            }
        }
        items?.let {
            put(
                key = "items",
                element = it.schema(),
            )
        }
        mapValue?.let {
            put(
                key = "additionalProperties",
                element = it.schema(),
            )
        }
        ref?.let {
            val path = "/\$defs/" + it
                .replace(
                    oldValue = "~",
                    newValue = "~0",
                ).replace(
                    oldValue = "/",
                    newValue = "~1",
                )
            val pointer = URI(null, null, "", path).toASCIIString()
            if (nullable) {
                putJsonArray(key = "anyOf") {
                    add(
                        element = buildJsonObject {
                            put(
                                key = "\$ref",
                                value = pointer,
                            )
                        },
                    )
                    add(
                        element = buildJsonObject {
                            put(
                                key = "type",
                                value = "null",
                            )
                        },
                    )
                }
            } else {
                put(
                    key = "\$ref",
                    value = pointer,
                )
            }
        }
        variants?.let { branches ->
            if (branches.isEmpty() && !nullable) {
                put(
                    key = "not",
                    element = buildJsonObject {},
                )
            } else {
                putJsonArray(key = "oneOf") {
                    branches.forEach { (serialName, variant) ->
                        add(
                            element = buildJsonObject {
                                put(
                                    key = "type",
                                    value = "array",
                                )
                                put(
                                    key = "minItems",
                                    value = 2,
                                )
                                put(
                                    key = "maxItems",
                                    value = 2,
                                )
                                putJsonArray(key = "prefixItems") {
                                    add(
                                        element = buildJsonObject {
                                            put(
                                                key = "const",
                                                value = serialName,
                                            )
                                        },
                                    )
                                    add(element = variant.schema())
                                }
                            },
                        )
                    }
                    if (nullable) {
                        add(
                            element = buildJsonObject {
                                put(
                                    key = "type",
                                    value = "null",
                                )
                            },
                        )
                    }
                }
            }
        }
        val detail = listOfNotNull(description.takeIf { it.isNotEmpty() }, unknownType?.let { "Tipo Kotlin: $it." })
        if (detail.isNotEmpty()) {
            put(
                key = "description",
                value = detail.joinToString(separator = " "),
            )
        }
        val patterns = rules.filter { it.runtimePattern != null }
        rules.filter { it.runtimePattern == null }.forEach {
            put(
                key = it.keyword,
                element = it.value,
            )
        }
        when (patterns.size) {
            0 -> Unit
            1 -> put(
                key = "pattern",
                element = patterns.single().value,
            )
            else -> putJsonArray(key = "allOf") {
                patterns.forEach {
                    add(
                        element = buildJsonObject {
                            put(
                                key = "pattern",
                                element = it.value,
                            )
                        },
                    )
                }
            }
        }
    }
}

internal data class PayloadObject(
    val description: String,
    val fields: List<PayloadField>,
) {
    fun schema(): JsonObject = buildJsonObject {
        put(
            key = "type",
            value = "object",
        )
        if (description.isNotEmpty()) {
            put(
                key = "description",
                value = description,
            )
        }
        putJsonObject(
            key = "properties",
        ) {
            fields.forEach {
                put(
                    key = it.name,
                    element = it.value.schema(description = it.description),
                )
            }
        }
        putJsonArray(key = "required") { fields.filter { it.required }.forEach { add(value = it.name) } }
        put(
            key = "additionalProperties",
            value = false,
        )
    }
}

internal data class IntentPayload(
    val serialName: String,
    val root: PayloadObject,
    val definitions: Map<String, PayloadObject>,
    val files: Set<KSFile>,
) {
    fun schema(): JsonObject = buildJsonObject {
        put(
            key = "\$schema",
            value = "https://json-schema.org/draft/2020-12/schema",
        )
        root.schema().forEach { (key, value) ->
            put(
                key = key,
                element = value,
            )
        }
        if (definitions.isNotEmpty()) {
            putJsonObject(key = "\$defs") {
                definitions.forEach { (name, shape) ->
                    put(
                        key = name,
                        element = shape.schema(),
                    )
                }
            }
        }
    }

    fun validatedObjects(): Set<String> {
        val validated = mutableSetOf<String>()
        do {
            val changed = validated.addAll(
                elements = definitions
                    .filterValues { shape ->
                        shape.fields.any { it.value.needsValidation(objects = validated) }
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
        val root = shape(
            declaration = declaration,
            owner = declaration.asStarProjectedType(),
        )
        return IntentPayload(
            serialName = declaration.serialName() ?: declaration.displayName(),
            root = root,
            definitions = definitions,
            files = files,
        )
    }

    private fun shape(
        declaration: KSClassDeclaration,
        owner: KSType,
    ): PayloadObject {
        declaration.containingFile?.let(block = files::add)
        val serializable = declaration.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null
        val parameters = declaration.primaryConstructor?.parameters.orEmpty()
        val properties = declaration.getDeclaredProperties().associateBy { it.simpleName.asString() }
        val constructor = parameters.filter { it.isVal || it.isVar }.associateBy { it.name?.asString().orEmpty() }
        val fields = if (serializable) {
            val inherited = declaration.superTypes
                .mapNotNull {
                    it.resolve().declaration.expandedDeclaration() as? KSClassDeclaration
                }.firstOrNull { parent ->
                    parent.classKind == ClassKind.CLASS && parent.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null
                }?.let { parent ->
                    shape(
                        declaration = parent,
                        owner = owner,
                    ).fields
                }.orEmpty()
            val names = constructor.keys.toList() + (properties.keys - constructor.keys).sorted()
            inherited + names.mapNotNull { name ->
                val property = properties[name] ?: return@mapNotNull null
                if (!property.hasBackingField || property.isDelegated() ||
                    property.serialAnnotation(name = "Transient") != null
                ) {
                    return@mapNotNull null
                }
                val required = property.serialAnnotation(name = "Required") != null ||
                    (constructor[name]?.let { !it.hasDefault } ?: (Modifier.LATEINIT in property.modifiers))
                field(
                    name = property.serialName() ?: name,
                    type = property.asMemberOf(containing = owner),
                    required = required,
                    property = property,
                )
            }
        } else {
            parameters.map {
                val name = it.name?.asString().orEmpty()
                field(
                    name = name,
                    type = it.type.resolve(),
                    required = !it.hasDefault,
                    property = properties[name],
                )
            }
        }
        return PayloadObject(
            description = declaration.description(),
            fields = fields,
        )
    }

    private fun field(
        name: String,
        type: KSType,
        required: Boolean,
        property: KSPropertyDeclaration?,
    ): PayloadField = PayloadField(
        name = name,
        kotlinType = type,
        required = required,
        description = property?.description().orEmpty(),
        value = value(type = type).copy(rules = property?.let(block = constraints::rules).orEmpty()),
    )

    private fun value(type: KSType): PayloadValue {
        if (type.isError) {
            return PayloadValue(unknownType = typeName(type = type))
        }
        val alias = type.declaration as? KSTypeAlias
        if (alias != null && alias.typeParameters.isEmpty()) {
            val expanded = alias.type.resolve()
            return value(type = if (type.isMarkedNullable) expanded.makeNullable() else expanded)
        }

        val declaration = type.declaration.expandedDeclaration()
        declaration.containingFile?.let(block = files::add)
        val name = declaration.displayName()
        val nullable = type.isMarkedNullable

        fun argument(index: Int) = type.arguments
            .getOrNull(index = index)
            ?.type
            ?.resolve()
        return when {
            name in integerTypes || name in unsignedTypes -> PayloadValue(
                type = "integer",
                nullable = nullable,
            )
            name in decimalTypes -> PayloadValue(
                type = "number",
                nullable = nullable,
            )
            name == "kotlin.String" -> PayloadValue(
                type = "string",
                nullable = nullable,
            )
            name == "kotlin.Boolean" -> PayloadValue(
                type = "boolean",
                nullable = nullable,
            )
            name in arrayTypes -> PayloadValue(
                type = "array",
                nullable = nullable,
                items = argument(index = 0)?.let(block = ::value) ?: PayloadValue(),
            )
            name in mapTypes &&
                argument(index = 0)?.let {
                    !it.isMarkedNullable &&
                        it.declaration.expandedDeclaration().displayName() == "kotlin.String"
                } ==
                true ->
                PayloadValue(
                    type = "object",
                    nullable = nullable,
                    mapValue = argument(index = 1)?.let(block = ::value) ?: PayloadValue(),
                )
            declaration is KSClassDeclaration && declaration.hasCustomSerializer() -> PayloadValue(
                unknownType = typeName(type = type),
            )
            declaration is KSClassDeclaration && declaration.classKind == ClassKind.ENUM_CLASS -> {
                val entries = declaration.declarations
                    .filterIsInstance<KSClassDeclaration>()
                    .filter { it.classKind == ClassKind.ENUM_ENTRY }
                    .map { it.serialName() ?: it.simpleName.asString() }
                    .toList()
                if (entries.isEmpty()) {
                    PayloadValue(
                        type = "string",
                        nullable = nullable,
                    )
                } else {
                    PayloadValue(
                        type = "string",
                        nullable = nullable,
                        enumValues = entries,
                    )
                }
            }
            declaration is KSClassDeclaration && Modifier.SEALED in declaration.modifiers &&
                declaration.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null -> {
                val variants = sealedVariants(declaration = declaration).sortedBy { it.displayName() }.associate {
                    variant ->
                    (variant.serialName() ?: variant.displayName()) to value(type = variant.asStarProjectedType())
                }
                PayloadValue(
                    nullable = nullable,
                    variants = variants,
                )
            }
            declaration is KSClassDeclaration && Modifier.SEALED !in declaration.modifiers &&
                (declaration.classKind == ClassKind.INTERFACE || Modifier.ABSTRACT in declaration.modifiers) -> {
                constraints.warnOpenPolymorphism(declaration = declaration)
                PayloadValue(unknownType = typeName(type = type))
            }
            declaration is KSClassDeclaration &&
                (declaration.isConcreteClass() || declaration.classKind == ClassKind.OBJECT) &&
                Modifier.VALUE !in declaration.modifiers &&
                declaration.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null -> {
                val key = typeName(type = type.makeNotNullable())
                when {
                    active[declaration] == key || key in definitions -> PayloadValue(
                        nullable = nullable,
                        ref = key,
                    )
                    declaration in active -> PayloadValue(unknownType = typeName(type = type))
                    else -> {
                        active[declaration] = key
                        definitions[key] = shape(
                            declaration = declaration,
                            owner = type.makeNotNullable(),
                        )
                        active.remove(key = declaration)
                        PayloadValue(
                            nullable = nullable,
                            ref = key,
                        )
                    }
                }
            }
            else -> PayloadValue(unknownType = typeName(type = type))
        }
    }

    private fun sealedVariants(declaration: KSClassDeclaration): Sequence<KSClassDeclaration> {
        declaration.containingFile?.let(block = files::add)
        return declaration.getSealedSubclasses().flatMap { child ->
            when {
                Modifier.SEALED in child.modifiers -> sealedVariants(declaration = child)
                Modifier.ABSTRACT in child.modifiers || child.classKind == ClassKind.INTERFACE -> {
                    constraints.warnOpenPolymorphism(declaration = child)
                    emptySequence()
                }
                else -> sequenceOf(element = child)
            }
        }
    }

    private companion object {
        val mapTypes = setOf("kotlin.collections.Map", "kotlin.collections.MutableMap")
        val unsignedTypes = setOf("kotlin.UByte", "kotlin.UShort", "kotlin.UInt", "kotlin.ULong")
    }
}
