package com.keltam.kore.compiler.generator

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.resolver.ResolvedNavigationBinding
import com.keltam.kore.compiler.resolver.ResolvedScreen
import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName

/** Genera los destinos tipados y los fragmentos que la app reúne por id de módulo. */
internal object DestinationGenerator {
    private const val NAVIGATION = "com.keltam.kore.navigation"
    val registry = ClassName(
        packageName = NAVIGATION,
        "KoreDestinationRegistry",
    )
    private val destination = ClassName(
        packageName = NAVIGATION,
        "KoreDestination",
    )
    private val result = ClassName(
        packageName = NAVIGATION,
        "KoreNavigationResult",
    )
    private val kind = ClassName(
        packageName = "com.keltam.kore",
        "DestinationKind",
    )
    private val json = ClassName(
        packageName = "kotlinx.serialization.json",
        "Json",
    )
    private val install = MemberName(
        packageName = NAVIGATION,
        simpleName = "koreDestination",
    )
    private val list = LIST.parameterizedBy(destination)
    private val shell = ClassName(
        packageName = NAVIGATION,
        "KoreShellEntry",
    )
    private val guard = ClassName(
        packageName = NAVIGATION,
        "KoreGuardEntry",
    )
    private val koin = ClassName(
        packageName = "org.koin.mp",
        "KoinPlatform",
    )
    private val transition = ClassName(
        packageName = NAVIGATION,
        "KoreTransitionEntry",
    )

    fun generate(
        hint: ModuleHint,
        screens: List<ResolvedScreen>,
        bindings: List<ResolvedNavigationBinding>,
    ): FileSpec {
        val validators = screens.mapIndexed {
            index,
            screen,
            ->
            IntentValidationGenerator(
                payload = screen.payload,
                index = index,
            )
        }
        val used = validators.filter { it.needed }
        val regexNames = used
            .flatMap { it.patterns }
            .distinct()
            .withIndex()
            .associate { (index, pattern) -> pattern to "routeRegex$index" }
        return FileSpec
            .builder(className = hint.destinationType)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .addAnnotation(annotationSpec = internalApiOptIn)
            .apply {
                addProperty(
                    propertySpec = PropertySpec
                        .builder(
                            name = "routeJson",
                            type = json,
                            KModifier.PRIVATE,
                        ).initializer(
                            format = "%T {\n  useArrayPolymorphism = true\n  encodeDefaults = true\n}",
                            json,
                        ).build(),
                )
                if (screens.any { it.deepLink != null }) {
                    addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = "linkJson",
                                type = json,
                                KModifier.PRIVATE,
                            ).initializer(
                                format = "%T(routeJson) { encodeDefaults = false }",
                                json,
                            ).build(),
                    )
                }
                regexNames.forEach { (pattern, name) ->
                    addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = name,
                                type = Regex::class,
                                KModifier.PRIVATE,
                            ).initializer(
                                format = "%T(%S)",
                                Regex::class,
                                pattern,
                            ).build(),
                    )
                }
                if (used.any { it.needsLength }) {
                    addFunction(funSpec = IntentValidationGenerator.lengthFunction)
                }
                used.flatMap { it.functions(regexNames = regexNames) }.forEach(action = ::addFunction)
            }.addType(
                typeSpec = TypeSpec
                    .objectBuilder(className = hint.destinationType)
                    .addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = "destinations",
                                type = list,
                            ).delegate(
                                codeBlock = CodeBlock
                                    .builder()
                                    .beginControlFlow(controlFlow = "lazy")
                                    .add(format = "listOf(\n")
                                    .indent()
                                    .apply {
                                        screens.zip(other = validators).forEach {
                                            (screen, validator) ->
                                            add(
                                                codeBlock = entry(
                                                    screen = screen,
                                                    validator = validator,
                                                ),
                                            )
                                        }
                                    }.unindent()
                                    .add(format = ")\n")
                                    .endControlFlow()
                                    .build(),
                            ).build(),
                    ).addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = "bindings",
                                type = LIST.parameterizedBy(ANY),
                            ).delegate(
                                codeBlock = CodeBlock
                                    .builder()
                                    .beginControlFlow(controlFlow = "lazy")
                                    .add(format = "listOf(\n")
                                    .indent()
                                    .apply {
                                        bindings.forEach { binding ->
                                            val key = binding.key.toClassName()
                                            val implementation = binding.implementation
                                            if (binding.guard != null) {
                                                addStatement(
                                                    format = "%T(%T::class) { %T.getKoin().get<%T>() },",
                                                    guard,
                                                    key,
                                                    koin,
                                                    binding.guard.type,
                                                )
                                            } else if (implementation is KSClassDeclaration) {
                                                addStatement(
                                                    format = "%T(%T::class, %T),",
                                                    transition,
                                                    key,
                                                    implementation.toClassName(),
                                                )
                                            } else {
                                                val function =
                                                    MemberName(
                                                        packageName = implementation.packageName.asString(),
                                                        simpleName = implementation.simpleName.asString(),
                                                    )
                                                addStatement(
                                                    format = "%T(%T::class) { %M(content = it) },",
                                                    shell,
                                                    key,
                                                    function,
                                                )
                                            }
                                        }
                                    }.unindent()
                                    .add(format = ")\n")
                                    .endControlFlow()
                                    .build(),
                            ).build(),
                    ).build(),
            ).build()
    }

    fun appRegistry(hint: ModuleHint): CodeBlock = if (!hint.hasDestinations) {
        CodeBlock.of(
            format = "%T(emptyList())",
            registry,
        )
    } else {
        CodeBlock.of(
            format =
                "%T.moduleDestinationProviders.entries.sortedBy { it.key }.flatMap { it.value() }.let { entries -> " +
                    "%T(entries.filterIsInstance<%T>(), entries.filterIsInstance<%T>(), entries.filterIsInstance<%T>(), entries.filterIsInstance<%T>()) }",
            hint.specType,
            registry,
            destination,
            shell,
            transition,
            guard,
        )
    }

    private fun entry(
        screen: ResolvedScreen,
        validator: IntentValidationGenerator,
    ): CodeBlock = CodeBlock
        .builder()
        .apply {
            val route = screen.route.toClassName()
            val graph = screen.graph.toClassName()
            val model = screen.viewModel.toClassName()
            val function =
                MemberName(
                    packageName = screen.function.packageName.asString(),
                    simpleName = screen.function.simpleName.asString(),
                )
            add(
                format = "%T(\n",
                destination,
            ).indent()
            addStatement(
                format = "route = %T::class,",
                route,
            )
            addStatement(
                format = "name = %S,",
                route.canonicalName,
            )
            addStatement(
                format = "serialName = %S,",
                screen.payload.serialName,
            )
            addStatement(
                format = "graph = %T,",
                graph,
            )
            addStatement(
                format = "kind = %T.%N,",
                kind,
                screen.kind,
            )
            addStatement(
                format = "description = %S,",
                screen.description,
            )
            addStatement(
                format = "viewModel = %T::class,",
                model,
            )
            screen.deepLink?.let {
                addStatement(
                    format = "deepLink = %S,",
                    it,
                )
                addStatement(
                    format = "routeDescriptor = %T.serializer().descriptor,",
                    route,
                )
            }
            if (screen.noShell) {
                addStatement(format = "shell = null,")
            }
            screen.shell?.let {
                addStatement(
                    format = "shell = %T::class,",
                    it.toClassName(),
                )
            }
            screen.transition?.let {
                addStatement(
                    format = "transition = %T::class,",
                    it.toClassName(),
                )
            }
            if (screen.guards.isNotEmpty()) {
                add(format = "screenGuards = listOf(")
                screen.guards.forEach {
                    add(
                        format = "%T::class, ",
                        it.toClassName(),
                    )
                }
                add(format = "),\n")
            }
            addStatement(
                format = "readRoute = { %M<%T>(it) },",
                MemberName(
                    packageName = NAVIGATION,
                    simpleName = "koreEntryRoute",
                ),
                route,
            )
            addStatement(
                format = "encodeRoute = { routeJson.encodeToJsonElement(%T.serializer(), it as %T) as %T },",
                route,
                route,
                ClassName(
                    packageName = "kotlinx.serialization.json",
                    "JsonObject",
                ),
            )
            if (screen.deepLink != null) {
                addStatement(
                    format = "encodeLinkArguments = { linkJson.encodeToJsonElement(%T.serializer(), it as %T) as %T },",
                    route,
                    route,
                    ClassName(
                        packageName = "kotlinx.serialization.json",
                        "JsonObject",
                    ),
                )
            }
            add(format = "decode = decode@{ json ->\n").indent()
            addStatement(format = "val fields = routeJson.parseToJsonElement(json)")
            addStatement(
                format = "val route = routeJson.decodeFromJsonElement(%T.serializer(), fields)",
                route,
            )
            if (validator.needed) {
                addStatement(
                    format = "val violations = %N(fields)",
                    validator.functionName,
                )
                addStatement(
                    format = "if (violations.isNotEmpty()) return@decode %T.InvalidArguments(violations)",
                    result,
                )
            }
            addStatement(
                format = "%T.Navigated(route)",
                result,
            )
            unindent().add(format = "},\n")
            add(format = "install = { controller, transition, registry ->\n").indent()
            addStatement(
                format = "%M<%T, %T>(%T.%N, controller, transition, registry) { %M() }",
                install,
                route,
                model,
                kind,
                screen.kind,
                function,
            )
            unindent().add(format = "},\n")
            unindent().add(format = "),\n")
        }.build()
}
