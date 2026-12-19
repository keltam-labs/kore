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
    val registry = ClassName(NAVIGATION, "KoreDestinationRegistry")
    private val destination = ClassName(NAVIGATION, "KoreDestination")
    private val result = ClassName(NAVIGATION, "KoreNavigationResult")
    private val kind = ClassName("com.keltam.kore", "DestinationKind")
    private val json = ClassName("kotlinx.serialization.json", "Json")
    private val install = MemberName(NAVIGATION, "koreDestination")
    private val list = LIST.parameterizedBy(destination)
    private val shell = ClassName(NAVIGATION, "KoreShellEntry")
    private val guard = ClassName(NAVIGATION, "KoreGuardEntry")
    private val koin = ClassName("org.koin.mp", "KoinPlatform")
    private val transition = ClassName(NAVIGATION, "KoreTransitionEntry")

    fun generate(
        hint: ModuleHint,
        screens: List<ResolvedScreen>,
        bindings: List<ResolvedNavigationBinding>,
    ): FileSpec {
        val validators = screens.mapIndexed { index, screen -> IntentValidationGenerator(screen.payload, index) }
        val used = validators.filter { it.needed }
        val regexNames = used
            .flatMap { it.patterns }
            .distinct()
            .withIndex()
            .associate { (index, pattern) -> pattern to "routeRegex$index" }
        return FileSpec
            .builder(hint.destinationType)
            .addFileComment(GENERATED_FILE_COMMENT)
            .addAnnotation(internalApiOptIn)
            .apply {
                addProperty(
                    PropertySpec
                        .builder("routeJson", json, KModifier.PRIVATE)
                        .initializer("%T {\n  useArrayPolymorphism = true\n  encodeDefaults = true\n}", json)
                        .build(),
                )
                if (screens.any { it.deepLink != null }) {
                    addProperty(
                        PropertySpec
                            .builder("linkJson", json, KModifier.PRIVATE)
                            .initializer("%T(routeJson) { encodeDefaults = false }", json)
                            .build(),
                    )
                }
                regexNames.forEach { (pattern, name) ->
                    addProperty(
                        PropertySpec
                            .builder(name, Regex::class, KModifier.PRIVATE)
                            .initializer("%T(%S)", Regex::class, pattern)
                            .build(),
                    )
                }
                if (used.any { it.needsLength }) {
                    addFunction(IntentValidationGenerator.lengthFunction)
                }
                used.flatMap { it.functions(regexNames) }.forEach(::addFunction)
            }.addType(
                TypeSpec
                    .objectBuilder(hint.destinationType)
                    .addProperty(
                        PropertySpec
                            .builder("destinations", list)
                            .delegate(
                                CodeBlock
                                    .builder()
                                    .beginControlFlow("lazy")
                                    .add("listOf(\n")
                                    .indent()
                                    .apply {
                                        screens.zip(validators).forEach {
                                            (screen, validator) ->
                                            add(entry(screen, validator))
                                        }
                                    }.unindent()
                                    .add(")\n")
                                    .endControlFlow()
                                    .build(),
                            ).build(),
                    ).addProperty(
                        PropertySpec
                            .builder("bindings", LIST.parameterizedBy(ANY))
                            .delegate(
                                CodeBlock
                                    .builder()
                                    .beginControlFlow("lazy")
                                    .add("listOf(\n")
                                    .indent()
                                    .apply {
                                        bindings.forEach { binding ->
                                            val key = binding.key.toClassName()
                                            val implementation = binding.implementation
                                            if (binding.guard != null) {
                                                addStatement(
                                                    "%T(%T::class) { %T.getKoin().get<%T>() },",
                                                    guard,
                                                    key,
                                                    koin,
                                                    binding.guard.type,
                                                )
                                            } else if (implementation is KSClassDeclaration) {
                                                addStatement(
                                                    "%T(%T::class, %T),",
                                                    transition,
                                                    key,
                                                    implementation.toClassName(),
                                                )
                                            } else {
                                                val function =
                                                    MemberName(
                                                        implementation.packageName.asString(),
                                                        implementation.simpleName.asString(),
                                                    )
                                                addStatement(
                                                    "%T(%T::class) { %M(content = it) },",
                                                    shell,
                                                    key,
                                                    function,
                                                )
                                            }
                                        }
                                    }.unindent()
                                    .add(")\n")
                                    .endControlFlow()
                                    .build(),
                            ).build(),
                    ).build(),
            ).build()
    }

    fun appRegistry(hint: ModuleHint): CodeBlock = if (!hint.hasDestinations) {
        CodeBlock.of("%T(emptyList())", registry)
    } else {
        CodeBlock.of(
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
            val function = MemberName(screen.function.packageName.asString(), screen.function.simpleName.asString())
            add("%T(\n", destination).indent()
            addStatement("route = %T::class,", route)
            addStatement("name = %S,", route.canonicalName)
            addStatement("serialName = %S,", screen.payload.serialName)
            addStatement("graph = %T,", graph)
            addStatement("kind = %T.%N,", kind, screen.kind)
            addStatement("description = %S,", screen.description)
            addStatement("viewModel = %T::class,", model)
            screen.deepLink?.let {
                addStatement("deepLink = %S,", it)
                addStatement("routeDescriptor = %T.serializer().descriptor,", route)
            }
            if (screen.noShell) {
                addStatement("shell = null,")
            }
            screen.shell?.let { addStatement("shell = %T::class,", it.toClassName()) }
            screen.transition?.let { addStatement("transition = %T::class,", it.toClassName()) }
            if (screen.guards.isNotEmpty()) {
                add("screenGuards = listOf(")
                screen.guards.forEach { add("%T::class, ", it.toClassName()) }
                add("),\n")
            }
            addStatement("readRoute = { %M<%T>(it) },", MemberName(NAVIGATION, "koreEntryRoute"), route)
            addStatement(
                "encodeRoute = { routeJson.encodeToJsonElement(%T.serializer(), it as %T) as %T },",
                route,
                route,
                ClassName("kotlinx.serialization.json", "JsonObject"),
            )
            if (screen.deepLink != null) {
                addStatement(
                    "encodeLinkArguments = { linkJson.encodeToJsonElement(%T.serializer(), it as %T) as %T },",
                    route,
                    route,
                    ClassName("kotlinx.serialization.json", "JsonObject"),
                )
            }
            add("decode = decode@{ json ->\n").indent()
            addStatement("val fields = routeJson.parseToJsonElement(json)")
            addStatement("val route = routeJson.decodeFromJsonElement(%T.serializer(), fields)", route)
            if (validator.needed) {
                addStatement("val violations = %N(fields)", validator.functionName)
                addStatement("if (violations.isNotEmpty()) return@decode %T.InvalidArguments(violations)", result)
            }
            addStatement("%T.Navigated(route)", result)
            unindent().add("},\n")
            add("install = { controller, transition, registry ->\n").indent()
            addStatement(
                "%M<%T, %T>(%T.%N, controller, transition, registry) { %M() }",
                install,
                route,
                model,
                kind,
                screen.kind,
                function,
            )
            unindent().add("},\n")
            unindent().add("),\n")
        }.build()
}
