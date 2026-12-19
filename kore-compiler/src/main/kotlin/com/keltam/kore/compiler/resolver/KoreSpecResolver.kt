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
        put(
            key = "id",
            value = id,
        )
        val descriptions = screens
            .filter { it.description.isNotEmpty() }
            .sortedBy { it.route.displayName() }
            .groupBy { it.viewModel.displayName() }
        putJsonArray(key = "screens") {
            screens.sortedBy { it.route.displayName() }.forEach { screen ->
                add(
                    element = buildJsonObject {
                        putJsonObject(key = "route") {
                            put(
                                key = "name",
                                value = screen.route.displayName(),
                            )
                            put(
                                key = "type",
                                value = screen.payload.serialName,
                            )
                        }
                        put(
                            key = "graph",
                            value = screen.graph.displayName(),
                        )
                        put(
                            key = "kind",
                            value = screen.kind,
                        )
                        screen.shell?.let {
                            put(
                                key = "shell",
                                value = checkNotNull(value = it.qualifiedName).asString(),
                            )
                        }
                        screen.transition?.let {
                            put(
                                key = "transition",
                                value = checkNotNull(value = it.qualifiedName).asString(),
                            )
                        }
                        putJsonArray(key = "guards") { screen.guards.forEach { add(value = it.displayName()) } }
                        put(
                            key = "description",
                            value = screen.description,
                        )
                        put(
                            key = "viewModel",
                            value = screen.viewModel.displayName(),
                        )
                        put(
                            key = "inputSchema",
                            element = screen.payload.schema(),
                        )
                        screen.deepLink?.let {
                            put(
                                key = "deepLink",
                                value = it,
                            )
                        }
                        if (!screen.driver) {
                            put(
                                key = "driver",
                                value = false,
                            )
                        }
                    },
                )
            }
        }
        if (navigationBindings.any { it.guard != null }) {
            putJsonArray(key = "guards") {
                navigationBindings.filter { it.guard != null }.sortedBy { it.key.displayName() }.forEach {
                    add(
                        element = buildJsonObject {
                            put(
                                key = "key",
                                value = it.key.displayName(),
                            )
                            put(
                                key = "implementation",
                                value = it.implementation.displayName(),
                            )
                        },
                    )
                }
            }
        }
        putJsonArray(key = "shells") {
            navigationBindings
                .filter { it.implementation is KSFunctionDeclaration }
                .sortedBy { it.key.displayName() }
                .forEach { shell ->
                    add(
                        element = buildJsonObject {
                            put(
                                key = "key",
                                value = checkNotNull(value = shell.key.qualifiedName).asString(),
                            )
                            put(
                                key = "function",
                                value = checkNotNull(value = shell.implementation.qualifiedName).asString(),
                            )
                        },
                    )
                }
        }
        putJsonArray(key = "graphs") {
            screens.map { it.graph.displayName() }.distinct().sorted().forEach { name ->
                add(
                    element = buildJsonObject {
                        put(
                            key = "name",
                            value = name,
                        )
                    },
                )
            }
        }
        putJsonArray(key = "viewModels") {
            viewModels
                .sortedBy {
                    it.declaration.displayName()
                }.forEach {
                    add(
                        element = viewModel(
                            model = it,
                            substates = substates,
                            payloads = payloads.getValue(key = it),
                            screenDescription = descriptions[it.declaration.displayName()]?.first()?.description,
                        ),
                    )
                }
        }
        putJsonArray(key = "useCases") {
            useCases.sortedBy { it.declaration.displayName() }.forEach { definition ->
                val declaration = definition.declaration as KSClassDeclaration
                val invoke = declaration.getDeclaredFunctions().first {
                    it.simpleName.asString() == "invoke" && it.getVisibility() == Visibility.PUBLIC &&
                        it.isOperatorInvoke()
                }
                add(
                    element = buildJsonObject {
                        put(
                            key = "name",
                            value = declaration.displayName(),
                        )
                        putJsonArray(
                            key = "params",
                        ) { invoke.parameters.forEach { add(element = field(parameter = it)) } }
                        put(
                            key = "result",
                            value = typeName(type = invoke.returnType?.resolve()),
                        )
                    },
                )
            }
        }
        putJsonArray(key = "repositories") {
            repositories.sortedBy { it.declaration.displayName() }.forEach { add(element = binding(definition = it)) }
        }
        putJsonArray(key = "dataSources") {
            dataSources.sortedBy { it.declaration.displayName() }.forEach { add(element = binding(definition = it)) }
        }
        putJsonArray(key = "apis") {
            remoteSources.sortedBy { it.spec.contract.canonicalName }.forEach { add(element = api(source = it)) }
        }
        putJsonArray(key = "substates") { substates.forEach { add(element = shape(declaration = it)) } }
    }

    fun substates(declarations: List<KSClassDeclaration>): List<KSClassDeclaration> = declarations
        .preferActualDeclarations()
        .filter { it.isOrExtends(qualifiedName = SUBSTATE) }
        .sortedBy { it.displayName() }

    private fun viewModel(
        model: ResolvedViewModel,
        substates: List<KSClassDeclaration>,
        payloads: Map<KSClassDeclaration, IntentPayload>,
        screenDescription: String?,
    ): JsonObject = buildJsonObject {
        val declaration = model.declaration
        val state = model.mviTypes.getOrNull(index = 0)
        val effect = model.mviTypes
            .getOrNull(index = 2)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration

        put(
            key = "name",
            value = declaration.displayName(),
        )
        put(
            key = "dispatchable",
            value = model.spec.dispatchable,
        )
        put(
            key = "description",
            value = screenDescription.orEmpty(),
        )
        putJsonObject(key = "uiState") {
            put(
                key = "name",
                value = typeName(type = state),
            )
            putJsonArray(key = "fields") {
                val stateClass = state?.declaration?.expandedDeclaration() as? KSClassDeclaration
                stateClass
                    ?.getAllProperties()
                    ?.filter { it.hasBackingField && !it.isDelegated() && it.getVisibility() != Visibility.PRIVATE }
                    ?.sortedBy { it.simpleName.asString() }
                    ?.forEach {
                        add(
                            element = field(
                                name = it.simpleName.asString(),
                                type = it.type.resolve(),
                                description = it.description(),
                            ),
                        )
                    }
            }
        }
        putJsonArray(key = "intents") {
            payloads.forEach {
                (declaration, payload) ->
                add(
                    element = intent(
                        declaration = declaration,
                        actions = model.spec.actions,
                        payload = payload,
                    ),
                )
            }
        }
        putJsonArray(key = "effects") {
            effect?.let {
                variants(declaration = it)
                    .sortedBy {
                        type ->
                        type.displayName()
                    }.forEach { type -> add(element = shape(declaration = type)) }
            }
        }
        putJsonArray(key = "substates") {
            substates
                .filter {
                    it.displayName().startsWith(
                        prefix = declaration.displayName() + ".",
                    )
                }.forEach { add(element = shape(declaration = it)) }
        }
    }

    fun payloads(
        model: ResolvedViewModel,
        constraints: IntentConstraints,
    ): Map<KSClassDeclaration, IntentPayload> {
        val root = model.mviTypes
            .getOrNull(index = 1)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration
            ?: return emptyMap()
        return variants(declaration = root)
            .distinctBy { it.displayName() }
            .sortedBy { it.displayName() }
            .filter { declaration ->
                Modifier.ABSTRACT !in declaration.modifiers && declaration.classKind != ClassKind.INTERFACE &&
                    model.spec.actions.any { declaration.isOrExtends(qualifiedName = it.intent.canonicalName) }
            }.associateWith { IntentPayloadResolver(constraints = constraints).resolve(declaration = it) }
    }

    private fun intent(
        declaration: KSClassDeclaration,
        actions: List<ActionSpec>,
        payload: IntentPayload,
    ): JsonObject = buildJsonObject {
        // El when generado ejecuta la primera rama compatible.
        val action = actions.first { declaration.isOrExtends(qualifiedName = it.intent.canonicalName) }
        put(
            key = "name",
            value = declaration.displayName(),
        )
        put(
            key = "type",
            value = payload.serialName,
        )
        put(
            key = "description",
            value = payload.root.description,
        )
        put(
            key = "inputSchema",
            element = payload.schema(),
        )
        putJsonArray(key = "fields") {
            payload.root.fields.forEach { field ->
                add(
                    element = buildJsonObject {
                        put(
                            key = "name",
                            value = field.name,
                        )
                        put(
                            key = "type",
                            value = typeName(type = field.kotlinType),
                        )
                        put(
                            key = "required",
                            value = field.required,
                        )
                    },
                )
            }
        }
        putJsonObject(key = "action") {
            put(
                key = "name",
                value = action.functionName,
            )
            put(
                key = "handles",
                value = action.intent.canonicalName,
            )
            if (!action.driver) {
                put(
                    key = "driver",
                    value = false,
                )
            }
            putJsonArray(key = "navigatesTo") {
                action.navigatesTo.forEach { route ->
                    add(
                        element = buildJsonObject {
                            put(
                                key = "name",
                                value = route.type.canonicalName,
                            )
                            put(
                                key = "type",
                                value = route.serialName,
                            )
                        },
                    )
                }
            }
            putJsonArray(key = "returnsResult") { action.returnsResult.forEach { add(value = it.canonicalName) } }
            if (action.takesNavigator) {
                put(
                    key = "navigates",
                    value = true,
                )
            }
        }
    }

    private fun variants(declaration: KSClassDeclaration): List<KSClassDeclaration> = if (Modifier.SEALED in
        declaration.modifiers
    ) {
        sealedChildren(declaration = declaration).flatMap(transform = ::variants)
    } else {
        listOf(element = declaration)
    }

    private fun sealedChildren(declaration: KSClassDeclaration): List<KSClassDeclaration> =
        if (Modifier.SEALED in declaration.modifiers) declaration.getSealedSubclasses().toList() else emptyList()

    private fun shape(declaration: KSClassDeclaration): JsonObject = buildJsonObject {
        put(
            key = "name",
            value = declaration.displayName(),
        )
        putJsonArray(
            key = "fields",
        ) { declaration.primaryConstructor?.parameters?.forEach { add(element = field(parameter = it)) } }
    }

    private fun binding(definition: ResolvedDefinition): JsonObject = buildJsonObject {
        put(
            key = "name",
            value = definition.declaration.displayName(),
        )
        putJsonArray(key = "registeredTypes") { definition.registeredTypes.sorted().forEach { add(value = it) } }
    }

    private fun api(source: ResolvedRemoteDataSource): JsonObject = buildJsonObject {
        put(
            key = "name",
            value = source.spec.contract.canonicalName,
        )
        source.spec.client?.let {
            put(
                key = "client",
                value = it,
            )
        }
        putJsonArray(key = "endpoints") {
            source.spec.functions
                .zip(other = source.functionDeclarations)
                .map { (function, declaration) ->
                    val signature = declaration.asMemberOf(containing = source.declaration.asStarProjectedType())

                    fun declaredOrResolved(
                        declared: KSType?,
                        resolved: KSType?,
                    ): KSType? = if (declared?.expandedType() != null) declared else resolved
                    buildJsonObject {
                        put(
                            key = "name",
                            value = function.name,
                        )
                        put(
                            key = "method",
                            value = function.method.uppercase(),
                        )
                        put(
                            key = "path",
                            value = function.path,
                        )
                        putJsonArray(key = "params") {
                            declaration.parameters.forEachIndexed { index, parameter ->
                                val type =
                                    declaredOrResolved(
                                        declared = parameter.type.resolve(),
                                        resolved = signature.parameterTypes[index],
                                    )
                                add(
                                    element = field(
                                        name = parameter.name?.asString().orEmpty(),
                                        type = type,
                                    ),
                                )
                            }
                        }
                        put(
                            key = "result",
                            value = typeName(
                                type = declaredOrResolved(
                                    declared = declaration.returnType?.resolve(),
                                    resolved = signature.returnType,
                                ),
                            ),
                        )
                    }
                }.sortedBy { it.toString() }
                .forEach { add(element = it) }
        }
    }

    private fun field(parameter: KSValueParameter): JsonObject = field(
        name = parameter.name?.asString().orEmpty(),
        type = parameter.type.resolve(),
    )

    private fun field(
        name: String,
        type: KSType?,
        description: String = "",
    ): JsonObject = buildJsonObject {
        put(
            key = "name",
            value = name,
        )
        put(
            key = "type",
            value = typeName(type = type),
        )
        if (description.isNotEmpty()) {
            put(
                key = "description",
                value = description,
            )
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
                        Variance.COVARIANT -> "out " + typeName(type = argument.type?.resolve())
                        Variance.CONTRAVARIANT -> "in " + typeName(type = argument.type?.resolve())
                        Variance.INVARIANT -> typeName(type = argument.type?.resolve())
                    }
                },
            )
        }
        if (type.isMarkedNullable) {
            append('?')
        }
    }
}
