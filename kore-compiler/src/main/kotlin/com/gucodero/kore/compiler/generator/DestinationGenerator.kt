package com.gucodero.kore.compiler.generator

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.gucodero.kore.compiler.model.ModuleHint
import com.gucodero.kore.compiler.resolver.ResolvedScreen
import com.gucodero.kore.compiler.resolver.expandedDeclaration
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
import com.squareup.kotlinpoet.ksp.toTypeName

/** Genera los destinos tipados y los fragmentos que la app reúne por id de módulo. */
internal object DestinationGenerator {
    private const val NAVIGATION = "com.gucodero.kore.navigation"
    val registry = ClassName(NAVIGATION, "KoreDestinationRegistry")
    private val destination = ClassName(NAVIGATION, "KoreDestination")
    private val result = ClassName(NAVIGATION, "KoreNavigationResult")
    private val kind = ClassName("com.gucodero.kore", "DestinationKind")
    private val json = ClassName("kotlinx.serialization.json", "Json")
    private val install = MemberName(NAVIGATION, "koreDestination")
    private val list = LIST.parameterizedBy(destination)

    fun generate(hint: ModuleHint, screens: List<ResolvedScreen>): FileSpec {
        val validators = screens.mapIndexed { index, screen -> IntentValidationGenerator(screen.payload, index) }
        val used = validators.filter { it.needed }
        val regexNames = used.flatMap { it.patterns }.distinct().withIndex()
            .associate { (index, pattern) -> pattern to "routeRegex$index" }
        return FileSpec.builder(hint.destinationType)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                addProperty(PropertySpec.builder("routeJson", json, KModifier.PRIVATE)
                    .initializer("%T { useArrayPolymorphism = true }", json).build())
                regexNames.forEach { (pattern, name) ->
                    addProperty(PropertySpec.builder(name, Regex::class, KModifier.PRIVATE)
                        .initializer("%T(%S)", Regex::class, pattern).build())
                }
                if (used.any { it.needsLength }) addFunction(IntentValidationGenerator.lengthFunction)
                used.flatMap { it.functions(regexNames) }.forEach(::addFunction)
            }
            .addType(TypeSpec.objectBuilder(hint.destinationType)
                .addProperty(PropertySpec.builder("destinations", list)
                    .delegate(CodeBlock.builder()
                        .beginControlFlow("lazy")
                        .add("listOf(\n").indent()
                        .apply {
                            screens.zip(validators).forEach { (screen, validator) -> add(entry(screen, validator)) }
                        }
                        .unindent().add(")\n")
                        .endControlFlow()
                        .build())
                    .build())
                .build())
            .build()
    }

    fun appRegistry(hint: ModuleHint): CodeBlock = if (!hint.hasDestinations) {
        CodeBlock.of("%T(emptyList())", registry)
    } else CodeBlock.of(
        "%T(%T.moduleDestinationProviders.entries.sortedBy { it.key }" +
            ".flatMap { entry -> entry.value().map { it as %T } })",
        registry, hint.specType, destination,
    )

    private fun entry(screen: ResolvedScreen, validator: IntentValidationGenerator): CodeBlock =
        CodeBlock.builder().apply {
            val route = screen.route.toClassName()
            val graph = screen.graph.toClassName()
            val model = screen.viewModel.toTypeName()
            val modelClass = screen.viewModel.declaration.expandedDeclaration() as KSClassDeclaration
            val function = MemberName(screen.function.packageName.asString(), screen.function.simpleName.asString())
            add("%T(\n", destination).indent()
            addStatement("route = %T::class,", route)
            addStatement("name = %S,", route.canonicalName)
            addStatement("serialName = %S,", screen.payload.serialName)
            addStatement("graph = %T,", graph)
            addStatement("kind = %T.%N,", kind, screen.kind)
            addStatement("description = %S,", screen.description)
            addStatement("viewModel = %T::class,", modelClass.toClassName())
            add("decode = decode@{ json ->\n").indent()
            addStatement("val fields = routeJson.parseToJsonElement(json)")
            addStatement("val route = routeJson.decodeFromJsonElement(%T.serializer(), fields)", route)
            if (validator.needed) {
                addStatement("val violations = %N(fields)", validator.functionName)
                addStatement("if (violations.isNotEmpty()) return@decode %T.InvalidArguments(violations)", result)
            }
            addStatement("%T.Navigated(route)", result)
            unindent().add("},\n")
            add("install = { controller ->\n").indent()
            addStatement("%M<%T, %T>(%T.%N, controller) { %M(%N = it) }",
                install, route, model, kind, screen.kind, function, screen.parameter)
            unindent().add("},\n")
            unindent().add("),\n")
        }.build()
}
