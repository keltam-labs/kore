package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.model.ActionSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Lee las declaraciones validadas y conserva sus tipos como texto, también cuando no son públicos. */
internal object KoreSpecResolver {
    private const val SUBSTATE = "com.keltam.kore.UiSubstate"

    fun module(
        id: String,
        viewModels: List<ResolvedViewModel>,
        useCases: List<ResolvedDefinition>,
        repositories: List<ResolvedDefinition>,
        dataSources: List<ResolvedDefinition>,
        remoteSources: List<ResolvedRemoteDataSource>,
        substates: List<KSClassDeclaration>,
        payloads: Map<ResolvedViewModel, Map<KSClassDeclaration, IntentPayload>>,
        screens: List<ResolvedScreen>,
        navigationBindings: List<ResolvedNavigationBinding>,
    ): JsonObject = buildJsonObject {
        put("id", id)
        val descriptions = screens
            .filter { it.description.isNotEmpty() }
            .sortedBy { it.route.displayName() }
            .groupBy { it.viewModel.displayName() }
        putJsonArray("screens") {
            screens.sortedBy { it.route.displayName() }.forEach { screen ->
                add(
                    buildJsonObject {
                        putJsonObject("route") {
                            put("name", screen.route.displayName())
                            put("type", screen.payload.serialName)
                        }
                        put("graph", screen.graph.displayName())
                        put("kind", screen.kind)
                        screen.shell?.let { put("shell", checkNotNull(it.qualifiedName).asString()) }
                        screen.transition?.let { put("transition", checkNotNull(it.qualifiedName).asString()) }
                        putJsonArray("guards") { screen.guards.forEach { add(it.displayName()) } }
                        put("description", screen.description)
                        put("viewModel", screen.viewModel.displayName())
                        put("inputSchema", screen.payload.schema())
                        screen.deepLink?.let { put("deepLink", it) }
                        if (!screen.driver) {
                            put("driver", false)
                        }
                    },
                )
            }
        }
        if (navigationBindings.any { it.guard != null }) {
            putJsonArray("guards") {
                navigationBindings.filter { it.guard != null }.sortedBy { it.key.displayName() }.forEach {
                    add(
                        buildJsonObject {
                            put("key", it.key.displayName())
                            put("implementation", it.implementation.displayName())
                        },
                    )
                }
            }
        }
        putJsonArray("shells") {
            navigationBindings
                .filter { it.implementation is KSFunctionDeclaration }
                .sortedBy { it.key.displayName() }
                .forEach { shell ->
                    add(
                        buildJsonObject {
                            put("key", checkNotNull(shell.key.qualifiedName).asString())
                            put("function", checkNotNull(shell.implementation.qualifiedName).asString())
                        },
                    )
                }
        }
        putJsonArray("graphs") {
            screens.map { it.graph.displayName() }.distinct().sorted().forEach { name ->
                add(buildJsonObject { put("name", name) })
            }
        }
        putJsonArray("viewModels") {
            viewModels
                .sortedBy {
                    it.declaration.displayName()
                }.forEach {
                    add(
                        viewModel(
                            it,
                            substates,
                            payloads.getValue(it),
                            descriptions[it.declaration.displayName()]?.first()?.description,
                        ),
                    )
                }
        }
        putJsonArray("useCases") {
            useCases.sortedBy { it.declaration.displayName() }.forEach { definition ->
                val declaration = definition.declaration as KSClassDeclaration
                val invoke = declaration.getDeclaredFunctions().first {
                    it.simpleName.asString() == "invoke" && it.getVisibility() == Visibility.PUBLIC &&
                        it.isOperatorInvoke()
                }
                add(
                    buildJsonObject {
                        put("name", declaration.displayName())
                        putJsonArray("params") { invoke.parameters.forEach { add(field(it)) } }
                        put("result", typeName(invoke.returnType?.resolve()))
                    },
                )
            }
        }
        putJsonArray("repositories") {
            repositories.sortedBy { it.declaration.displayName() }.forEach { add(binding(it)) }
        }
        putJsonArray("dataSources") {
            dataSources.sortedBy { it.declaration.displayName() }.forEach { add(binding(it)) }
        }
        putJsonArray("apis") {
            remoteSources.sortedBy { it.spec.contract.canonicalName }.forEach { add(api(it)) }
        }
        putJsonArray("substates") { substates.forEach { add(shape(it)) } }
    }

    fun substates(declarations: List<KSClassDeclaration>): List<KSClassDeclaration> = declarations
        .preferActualDeclarations()
        .filter { it.isOrExtends(SUBSTATE) }
        .sortedBy { it.displayName() }

    private fun viewModel(
        model: ResolvedViewModel,
        substates: List<KSClassDeclaration>,
        payloads: Map<KSClassDeclaration, IntentPayload>,
        screenDescription: String?,
    ): JsonObject = buildJsonObject {
        val declaration = model.declaration
        val state = model.mviTypes.getOrNull(0)
        val effect = model.mviTypes
            .getOrNull(2)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration

        put("name", declaration.displayName())
        put("dispatchable", model.spec.dispatchable)
        put("description", screenDescription.orEmpty())
        putJsonObject("uiState") {
            put("name", typeName(state))
            putJsonArray("fields") {
                val stateClass = state?.declaration?.expandedDeclaration() as? KSClassDeclaration
                stateClass
                    ?.getAllProperties()
                    ?.filter { it.hasBackingField && !it.isDelegated() && it.getVisibility() != Visibility.PRIVATE }
                    ?.sortedBy { it.simpleName.asString() }
                    ?.forEach { add(field(it.simpleName.asString(), it.type.resolve(), it.description())) }
            }
        }
        putJsonArray("intents") {
            payloads.forEach { (declaration, payload) -> add(intent(declaration, model.spec.actions, payload)) }
        }
        putJsonArray("effects") {
            effect?.let { variants(it).sortedBy { type -> type.displayName() }.forEach { type -> add(shape(type)) } }
        }
        putJsonArray("substates") {
            substates.filter { it.displayName().startsWith(declaration.displayName() + ".") }.forEach { add(shape(it)) }
        }
    }

    fun payloads(
        model: ResolvedViewModel,
        constraints: IntentConstraints,
    ): Map<KSClassDeclaration, IntentPayload> {
        val root = model.mviTypes
            .getOrNull(1)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration
            ?: return emptyMap()
        return variants(root)
            .distinctBy { it.displayName() }
            .sortedBy { it.displayName() }
            .filter { declaration ->
                Modifier.ABSTRACT !in declaration.modifiers && declaration.classKind != ClassKind.INTERFACE &&
                    model.spec.actions.any { declaration.isOrExtends(it.intent.canonicalName) }
            }.associateWith { IntentPayloadResolver(constraints).resolve(it) }
    }

    private fun intent(
        declaration: KSClassDeclaration,
        actions: List<ActionSpec>,
        payload: IntentPayload,
    ): JsonObject = buildJsonObject {
        // El when generado ejecuta la primera rama compatible.
        val action = actions.first { declaration.isOrExtends(it.intent.canonicalName) }
        put("name", declaration.displayName())
        put("type", payload.serialName)
        put("description", payload.root.description)
        put("inputSchema", payload.schema())
        putJsonArray("fields") {
            payload.root.fields.forEach { field ->
                add(
                    buildJsonObject {
                        put("name", field.name)
                        put("type", typeName(field.kotlinType))
                        put("required", field.required)
                    },
                )
            }
        }
        putJsonObject("action") {
            put("name", action.functionName)
            put("handles", action.intent.canonicalName)
            if (!action.driver) {
                put("driver", false)
            }
            putJsonArray("navigatesTo") {
                action.navigatesTo.forEach { route ->
                    add(
                        buildJsonObject {
                            put("name", route.type.canonicalName)
                            put("type", route.serialName)
                        },
                    )
                }
            }
            putJsonArray("returnsResult") { action.returnsResult.forEach { add(it.canonicalName) } }
            if (action.takesNavigator) {
                put("navigates", true)
            }
        }
    }

    private fun variants(declaration: KSClassDeclaration): List<KSClassDeclaration> = if (Modifier.SEALED in
        declaration.modifiers
    ) {
        sealedChildren(declaration).flatMap(::variants)
    } else {
        listOf(declaration)
    }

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

    private fun api(source: ResolvedRemoteDataSource): JsonObject = buildJsonObject {
        put("name", source.spec.contract.canonicalName)
        source.spec.client?.let { put("client", it) }
        putJsonArray("endpoints") {
            source.spec.functions
                .zip(source.functionDeclarations)
                .map { (function, declaration) ->
                    val signature = declaration.asMemberOf(source.declaration.asStarProjectedType())

                    fun declaredOrResolved(
                        declared: KSType?,
                        resolved: KSType?,
                    ): KSType? = if (declared?.expandedType() != null) declared else resolved
                    buildJsonObject {
                        put("name", function.name)
                        put("method", function.method.uppercase())
                        put("path", function.path)
                        putJsonArray("params") {
                            declaration.parameters.forEachIndexed { index, parameter ->
                                val type = declaredOrResolved(parameter.type.resolve(), signature.parameterTypes[index])
                                add(field(parameter.name?.asString().orEmpty(), type))
                            }
                        }
                        put(
                            "result",
                            typeName(declaredOrResolved(declaration.returnType?.resolve(), signature.returnType)),
                        )
                    }
                }.sortedBy { it.toString() }
                .forEach { add(it) }
        }
    }

    private fun field(parameter: KSValueParameter): JsonObject =
        field(parameter.name?.asString().orEmpty(), parameter.type.resolve())

    private fun field(
        name: String,
        type: KSType?,
        description: String = "",
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("type", typeName(type))
        if (description.isNotEmpty()) {
            put("description", description)
        }
    }
}

internal fun typeName(type: KSType?): String {
    if (type == null || type.isError) {
        return "?"
    }
    return buildString {
        append(type.declaration.displayName())
        if (type.arguments.isNotEmpty()) {
            append(
                type.arguments.joinToString(
                    prefix = "<",
                    postfix = ">",
                ) { argument ->
                    when (argument.variance) {
                        Variance.STAR -> "*"
                        Variance.COVARIANT -> "out " + typeName(argument.type?.resolve())
                        Variance.CONTRAVARIANT -> "in " + typeName(argument.type?.resolve())
                        Variance.INVARIANT -> typeName(argument.type?.resolve())
                    }
                },
            )
        }
        if (type.isMarkedNullable) {
            append('?')
        }
    }
}
