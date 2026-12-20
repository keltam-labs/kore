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
import com.keltam.kore.compiler.model.ActionSpec as ResolvedAction
import com.keltam.kore.spec.ActionSpec
import com.keltam.kore.spec.ApiSpec
import com.keltam.kore.spec.BindingSpec
import com.keltam.kore.spec.CallableSpec
import com.keltam.kore.spec.EndpointSpec
import com.keltam.kore.spec.FieldSpec
import com.keltam.kore.spec.GraphSpec
import com.keltam.kore.spec.GuardSpec
import com.keltam.kore.spec.IntentFieldSpec
import com.keltam.kore.spec.IntentSpec
import com.keltam.kore.spec.KoreSpecJson
import com.keltam.kore.spec.ModuleSpec
import com.keltam.kore.spec.RouteSpec
import com.keltam.kore.spec.ScreenKind
import com.keltam.kore.spec.ScreenShell
import com.keltam.kore.spec.ScreenSpec
import com.keltam.kore.spec.ShapeSpec
import com.keltam.kore.spec.ShellSpec
import com.keltam.kore.spec.ViewModelSpec

/** Reads validated declarations and keeps types as text even when they are not public. */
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
    ): ModuleSpec {
        val destinations = screens.sortedBy { it.route.displayName() }
        val descriptions = destinations.filter { it.description.isNotEmpty() }.groupBy { it.viewModel.displayName() }
        val bindings = navigationBindings.sortedBy { it.key.displayName() }
        return ModuleSpec(
            id = id,
            screens = destinations.map { screen ->
                ScreenSpec(
                    route = RouteSpec(
                        name = screen.route.displayName(),
                        type = screen.payload.serialName,
                    ),
                    graph = screen.graph.displayName(),
                    kind = ScreenKind.valueOf(value = screen.kind),
                    shell = screen.shell?.let { ScreenShell.Override(key = it.displayName()) } ?: ScreenShell.Inherit,
                    transition = screen.transition?.displayName(),
                    guards = screen.guards.map { it.displayName() },
                    description = screen.description,
                    viewModel = screen.viewModel.displayName(),
                    inputSchema = screen.payload.schema(),
                    deepLink = screen.deepLink,
                    driver = screen.driver.takeUnless { it },
                )
            },
            guards = bindings
                .filter { it.guard != null }
                .map {
                    GuardSpec(
                        key = it.key.displayName(),
                        implementation = it.implementation.displayName(),
                    )
                }.ifEmpty { null },
            shells = bindings.filter { it.implementation is KSFunctionDeclaration }.map {
                ShellSpec(
                    key = it.key.displayName(),
                    function = checkNotNull(value = it.implementation.qualifiedName).asString(),
                )
            },
            graphs = screens
                .map { it.graph.displayName() }
                .distinct()
                .sorted()
                .map { GraphSpec(name = it) },
            viewModels = viewModels.sortedBy { it.declaration.displayName() }.map {
                viewModel(
                    model = it,
                    substates = substates,
                    payloads = payloads.getValue(key = it),
                    screenDescription = descriptions[it.declaration.displayName()]?.first()?.description,
                )
            },
            useCases = useCases.sortedBy { it.declaration.displayName() }.map { definition ->
                val declaration = definition.declaration as KSClassDeclaration
                val invoke = declaration.getDeclaredFunctions().first {
                    it.simpleName.asString() == "invoke" && it.getVisibility() == Visibility.PUBLIC &&
                        it.isOperatorInvoke()
                }
                CallableSpec(
                    name = declaration.displayName(),
                    params = invoke.parameters.map { field(parameter = it) },
                    result = typeName(type = invoke.returnType?.resolve()),
                )
            },
            repositories = repositories.sortedBy { it.declaration.displayName() }.map(transform = ::binding),
            dataSources = dataSources.sortedBy { it.declaration.displayName() }.map(transform = ::binding),
            apis = remoteSources.sortedBy { it.spec.contract.canonicalName }.map(transform = ::api),
            substates = substates.map(transform = ::shape),
        )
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
    ): ViewModelSpec {
        val declaration = model.declaration
        val state = model.mviTypes.getOrNull(index = 0)
        val effect = model.mviTypes
            .getOrNull(index = 2)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration

        val stateClass = state?.declaration?.expandedDeclaration() as? KSClassDeclaration
        val fields = stateClass
            ?.getAllProperties()
            ?.filter { it.hasBackingField && !it.isDelegated() && it.getVisibility() != Visibility.PRIVATE }
            ?.sortedBy { it.simpleName.asString() }
            ?.map {
                field(
                    name = it.simpleName.asString(),
                    type = it.type.resolve(),
                    description = it.description(),
                )
            }?.toList()
            .orEmpty()
        return ViewModelSpec(
            name = declaration.displayName(),
            dispatchable = model.spec.dispatchable,
            description = screenDescription.orEmpty(),
            uiState = ShapeSpec(
                name = typeName(type = state),
                fields = fields,
            ),
            intents = payloads.map { (type, payload) ->
                intent(
                    declaration = type,
                    actions = model.spec.actions,
                    payload = payload,
                )
            },
            effects = effect
                ?.let { variants(declaration = it) }
                .orEmpty()
                .sortedBy { it.displayName() }
                .map(transform = ::shape),
            substates = substates
                .filter { it.displayName().startsWith(prefix = declaration.displayName() + ".") }
                .map(transform = ::shape),
        )
    }

    fun payloads(
        model: ResolvedViewModel,
        constraints: IntentConstraints,
    ): Map<KSClassDeclaration, IntentPayload> {
        val root = model.mviTypes
            .getOrNull(index = 1)
            ?.declaration
            ?.expandedDeclaration() as? KSClassDeclaration ?: return emptyMap()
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
        actions: List<ResolvedAction>,
        payload: IntentPayload,
    ): IntentSpec {
        // The generated when executes the first matching branch.
        val action = actions.first { declaration.isOrExtends(qualifiedName = it.intent.canonicalName) }
        return IntentSpec(
            name = declaration.displayName(),
            type = payload.serialName,
            description = payload.root.description,
            inputSchema = payload.schema(),
            fields = payload.root.fields.map {
                IntentFieldSpec(
                    name = it.name,
                    type = typeName(type = it.kotlinType),
                    required = it.required,
                )
            },
            action = ActionSpec(
                name = action.functionName,
                handles = action.intent.canonicalName,
                driver = action.driver.takeUnless { it },
                navigatesTo = action.navigatesTo.map {
                    RouteSpec(
                        name = it.type.canonicalName,
                        type = it.serialName,
                    )
                },
                returnsResult = action.returnsResult.map { it.canonicalName },
                navigates = action.takesNavigator.takeIf { it },
            ),
        )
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

    private fun shape(declaration: KSClassDeclaration): ShapeSpec = ShapeSpec(
        name = declaration.displayName(),
        fields = declaration.primaryConstructor
            ?.parameters
            .orEmpty()
            .map { field(parameter = it) },
    )

    private fun binding(definition: ResolvedDefinition): BindingSpec = BindingSpec(
        name = definition.declaration.displayName(),
        registeredTypes = definition.registeredTypes.sorted(),
    )

    private fun api(source: ResolvedRemoteDataSource): ApiSpec = ApiSpec(
        name = source.spec.contract.canonicalName,
        client = source.spec.client,
        endpoints = source.spec.functions
            .zip(other = source.functionDeclarations)
            .map { (function, declaration) ->
                val signature = declaration.asMemberOf(containing = source.declaration.asStarProjectedType())

                fun declaredOrResolved(
                    declared: KSType?,
                    resolved: KSType?,
                ): KSType? = if (declared?.expandedType() != null) declared else resolved
                EndpointSpec(
                    name = function.name,
                    method = function.method.uppercase(),
                    path = function.path,
                    params = declaration.parameters.mapIndexed { index, parameter ->
                        field(
                            name = parameter.name?.asString().orEmpty(),
                            type = declaredOrResolved(
                                declared = parameter.type.resolve(),
                                resolved = signature.parameterTypes[index],
                            ),
                        )
                    },
                    result = typeName(
                        type = declaredOrResolved(
                            declared = declaration.returnType?.resolve(),
                            resolved = signature.returnType,
                        ),
                    ),
                )
            }.sortedBy { KoreSpecJson.encodeToString(value = it) },
    )

    private fun field(parameter: KSValueParameter): FieldSpec = field(
        name = parameter.name?.asString().orEmpty(),
        type = parameter.type.resolve(),
    )

    private fun field(
        name: String,
        type: KSType?,
        description: String = "",
    ): FieldSpec = FieldSpec(
        name = name,
        type = typeName(type = type),
        description = description.ifEmpty { null },
    )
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
