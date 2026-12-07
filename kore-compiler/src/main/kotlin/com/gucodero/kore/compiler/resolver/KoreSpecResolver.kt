package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance
import com.google.devtools.ksp.symbol.Visibility
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.ActionSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Lee las declaraciones validadas y conserva sus tipos como texto, también cuando no son públicos. */
internal object KoreSpecResolver {
    private const val SUBSTATE = "com.gucodero.kore.UiSubstate"
    private const val KTORFIT_HTTP = "de.jensklingenberg.ktorfit.http."
    private val methods = setOf("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "HTTP")

    fun module(
        id: String,
        viewModels: List<ResolvedViewModel>,
        useCases: List<ResolvedDefinition>,
        repositories: List<ResolvedDefinition>,
        dataSources: List<ResolvedDefinition>,
        apis: List<ResolvedApi>,
        substates: List<KSClassDeclaration>,
    ): JsonObject = buildJsonObject {
        put("id", id)
        putJsonArray("viewModels") {
            viewModels.sortedBy { it.declaration.displayName() }.forEach { add(viewModel(it, substates)) }
        }
        putJsonArray("useCases") {
            useCases.sortedBy { it.declaration.displayName() }.forEach { definition ->
                val declaration = definition.declaration as KSClassDeclaration
                val invoke = declaration.getDeclaredFunctions().first {
                    it.simpleName.asString() == "invoke" && it.getVisibility() == Visibility.PUBLIC && it.isOperatorInvoke()
                }
                add(buildJsonObject {
                    put("name", declaration.displayName())
                    putJsonArray("params") { invoke.parameters.forEach { add(field(it)) } }
                    put("result", typeName(invoke.returnType?.resolve()))
                })
            }
        }
        putJsonArray("repositories") {
            repositories.sortedBy { it.declaration.displayName() }.forEach { add(binding(it)) }
        }
        putJsonArray("dataSources") {
            dataSources.sortedBy { it.declaration.displayName() }.forEach { add(binding(it)) }
        }
        putJsonArray("apis") {
            apis.sortedBy { it.spec.api.canonicalName }.forEach { add(api(it)) }
        }
        putJsonArray("substates") { substates.forEach { add(shape(it)) } }
    }

    fun substates(declarations: List<KSClassDeclaration>): List<KSClassDeclaration> =
        declarations.preferActualDeclarations()
            .filter { it.isOrExtends(SUBSTATE) }
            .sortedBy { it.displayName() }

    private fun viewModel(model: ResolvedViewModel, substates: List<KSClassDeclaration>): JsonObject = buildJsonObject {
        val declaration = model.declaration
        val state = model.mviTypes.getOrNull(0)
        val intent = model.mviTypes.getOrNull(1)?.declaration?.expandedDeclaration() as? KSClassDeclaration
        val effect = model.mviTypes.getOrNull(2)?.declaration?.expandedDeclaration() as? KSClassDeclaration

        put("name", declaration.displayName())
        put("dispatchable", model.spec.dispatchable)
        put("description", (declaration.findAnnotation(KoreNames.KORE_MODEL)?.argument("description") as? String).orEmpty())
        putJsonObject("uiState") {
            put("name", typeName(state))
            putJsonArray("fields") {
                val stateClass = state?.declaration?.expandedDeclaration() as? KSClassDeclaration
                stateClass?.getAllProperties()
                    ?.filter { it.hasBackingField && !it.isDelegated() && it.getVisibility() != Visibility.PRIVATE }
                    ?.sortedBy { it.simpleName.asString() }
                    ?.forEach { add(field(it.simpleName.asString(), it.type.resolve())) }
            }
        }
        putJsonArray("intents") {
            intent?.let { root ->
                variants(root).distinctBy { it.displayName() }.sortedBy { it.displayName() }
                    .mapNotNull { intent(it, model.spec.actions) }
                    .forEach { add(it) }
            }
        }
        putJsonArray("effects") {
            effect?.let { variants(it).sortedBy { type -> type.displayName() }.forEach { type -> add(shape(type)) } }
        }
        putJsonArray("substates") {
            substates.filter { it.displayName().startsWith(declaration.displayName() + ".") }.forEach { add(shape(it)) }
        }
    }

    private fun intent(declaration: KSClassDeclaration, actions: List<ActionSpec>): JsonObject? {
        if (Modifier.ABSTRACT in declaration.modifiers || declaration.classKind == ClassKind.INTERFACE) return null
        // El when generado ejecuta la primera rama compatible, incluso si la hoja pertenece a dos sellados.
        val action = actions.firstOrNull { declaration.isOrExtends(it.intent.canonicalName) } ?: return null
        return buildJsonObject {
            put("name", declaration.displayName())
            val serialName = declaration.findAnnotation("kotlinx.serialization.SerialName")?.argument("value") as? String
            put("type", serialName ?: declaration.displayName())
            putJsonArray("fields") { intentFields(declaration).forEach { add(it) } }
            putJsonObject("action") {
                put("name", action.functionName)
                put("description", action.description)
                put("handles", action.intent.canonicalName)
            }
        }
    }

    private fun intentFields(declaration: KSClassDeclaration): List<JsonObject> {
        val parameters = declaration.primaryConstructor?.parameters.orEmpty()
        if (declaration.findAnnotation("kotlinx.serialization.Serializable") == null) {
            return parameters.map { parameter ->
                intentField(parameter.name?.asString().orEmpty(), parameter.type.resolve(), !parameter.hasDefault)
            }
        }

        val constructorProperties = parameters.filter { it.isVal || it.isVar }.associateBy { it.name?.asString().orEmpty() }
        val properties = declaration.getDeclaredProperties().associateBy { it.simpleName.asString() }
        val names = constructorProperties.keys.toList() + (properties.keys - constructorProperties.keys).sorted()
        val inherited = declaration.superTypes.mapNotNull {
            it.resolve().declaration.expandedDeclaration() as? KSClassDeclaration
        }.firstOrNull {
            it.classKind == ClassKind.CLASS && it.findAnnotation("kotlinx.serialization.Serializable") != null
        }?.let(::intentFields).orEmpty()

        return inherited + names.mapNotNull { name ->
            val property = properties[name] ?: return@mapNotNull null
            if (!property.hasBackingField || property.isDelegated() ||
                property.findAnnotation("kotlinx.serialization.Transient") != null
            ) {
                return@mapNotNull null
            }
            val serialName = property.findAnnotation("kotlinx.serialization.SerialName")?.argument("value") as? String
            val required = property.findAnnotation("kotlinx.serialization.Required") != null ||
                (constructorProperties[name]?.let { !it.hasDefault } ?: (Modifier.LATEINIT in property.modifiers))
            intentField(serialName ?: name, property.type.resolve(), required)
        }
    }

    private fun intentField(name: String, type: KSType, required: Boolean): JsonObject = buildJsonObject {
        put("name", name)
        put("type", typeName(type))
        put("required", required)
    }

    private fun variants(declaration: KSClassDeclaration): List<KSClassDeclaration> =
        if (Modifier.SEALED in declaration.modifiers) sealedChildren(declaration).flatMap(::variants) else listOf(declaration)

    private fun sealedChildren(declaration: KSClassDeclaration): List<KSClassDeclaration> =
        if (Modifier.SEALED in declaration.modifiers) declaration.getSealedSubclasses().toList() else emptyList()

    private fun shape(declaration: KSClassDeclaration): JsonObject = buildJsonObject {
        put("name", declaration.displayName())
        putJsonArray("fields") { declaration.primaryConstructor?.parameters?.forEach { add(field(it)) } }
    }

    private fun binding(definition: ResolvedDefinition): JsonObject = buildJsonObject {
        put("name", definition.declaration.displayName())
        putJsonArray("registeredTypes") { definition.registeredTypes.sorted().forEach { add(it) } }
    }

    private fun api(api: ResolvedApi): JsonObject = buildJsonObject {
        put("name", api.spec.api.canonicalName)
        api.spec.ktorfit?.let { put("ktorfit", it) }
        putJsonArray("endpoints") {
            api.declaration.getAllFunctions().mapNotNull { function ->
                val http = function.annotations.firstOrNull {
                    val name = it.annotationType.resolve().declaration.expandedDeclaration().displayName()
                    name.startsWith(KTORFIT_HTTP) && name.removePrefix(KTORFIT_HTTP) in methods
                } ?: return@mapNotNull null
                val annotation = http.annotationType.resolve().declaration.expandedDeclaration().simpleName.asString()
                buildJsonObject {
                    put("name", function.simpleName.asString())
                    put("method", if (annotation == "HTTP") (http.argument("method") as? String).orEmpty() else annotation)
                    put("path", (http.argument("value") as? String ?: http.argument("path") as? String).orEmpty())
                    putJsonArray("params") { function.parameters.forEach { add(field(it)) } }
                    put("result", typeName(function.returnType?.resolve()))
                }
            }.sortedBy { it.toString() }.forEach { add(it) }
        }
    }

    private fun field(parameter: KSValueParameter): JsonObject =
        field(parameter.name?.asString().orEmpty(), parameter.type.resolve())

    private fun field(name: String, type: KSType): JsonObject = buildJsonObject {
        put("name", name)
        put("type", typeName(type))
    }

    private fun typeName(type: KSType?): String {
        if (type == null || type.isError) return "?"
        return buildString {
            append(type.declaration.displayName())
            if (type.arguments.isNotEmpty()) {
                append(type.arguments.joinToString(prefix = "<", postfix = ">") { argument ->
                    when (argument.variance) {
                        Variance.STAR -> "*"
                        Variance.COVARIANT -> "out " + typeName(argument.type?.resolve())
                        Variance.CONTRAVARIANT -> "in " + typeName(argument.type?.resolve())
                        Variance.INVARIANT -> typeName(argument.type?.resolve())
                    }
                })
            }
            if (type.isMarkedNullable) append('?')
        }
    }
}
