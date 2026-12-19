package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.ClientInstanceSpec
import com.keltam.kore.compiler.model.DefinitionSpec
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.InjectedParamSpec
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec

/** Genera la pista, su módulo de Koin y la API con la que el consumidor lo carga. */
internal object KoinModuleGenerator {
    /** Cuántas definiciones van en cada `module { }` generado. */
    const val DEFINITIONS_PER_MODULE = 50

    fun generate(
        hint: ModuleHint,
        included: List<ModuleHint> = emptyList(),
        viewModels: List<ViewModelSpec>,
        registerDestinations: Boolean = false,
        registerDriver: Boolean = false,
        stateEncoders: Set<ClassName> = emptySet(),
        httpClients: List<ClientInstanceSpec> = emptyList(),
        generalDefinitions: List<DefinitionSpec> = emptyList(),
        dataSources: List<DefinitionSpec> = emptyList(),
        repositories: List<DefinitionSpec> = emptyList(),
        useCases: List<DefinitionSpec> = emptyList(),
    ): FileSpec {
        val definitions = httpClients.sortedBy { it.name.orEmpty() }.map(::clientDefinition) +
            definitionsOf(generalDefinitions) +
            definitionsOf(dataSources) +
            definitionsOf(repositories) +
            definitionsOf(useCases) +
            viewModels.sortedBy { it.viewModel.canonicalName }.map {
                viewModelDefinition(
                    it,
                    it.viewModel in stateEncoders,
                )
            }
        val navigation = if (registerDestinations) {
            listOf(
                CodeBlock.of("single(createdAtStart = true) { destinationRegistry }\n"),
            )
        } else {
            emptyList()
        }
        val driver = if (registerDriver) {
            listOf(
                CodeBlock.of("single { %T() }\n", KoreNames.KORE_NAVIGATION),
                CodeBlock.of(
                    "single { %T(get(), koreSpec, getOrNull<%T>()) }\n",
                    KoreNames.KORE_DRIVER,
                    KoreNames.KORE_DRIVER_POLICY,
                ),
            )
        } else {
            emptyList()
        }
        val chunks = (definitions + navigation + driver).chunked(DEFINITIONS_PER_MODULE)

        // Un solo `module { }` con muchas definiciones puede pasar el límite de 64 KB por método de la JVM: con más de
        // un bloque, cada uno va en su propio módulo y el principal solo los incluye.
        val parts = if (chunks.size <= 1) {
            emptyList()
        } else {
            chunks.mapIndexed { index, chunk ->
                PropertySpec
                    .builder("localModulePart${index + 1}", KoreNames.KOIN_MODULE, KModifier.PRIVATE)
                    .initializer(moduleOf(chunk))
                    .build()
            }
        }
        val hasQueues = repositories.any { it.queued != null }
        val includes = parts.map { CodeBlock.of("%N", it) } + included.map { moduleReference(it) } +
            if (hasQueues) listOf(CodeBlock.of("%M", KoreNames.SYNC_MODULE)) else emptyList()
        val localModule = PropertySpec
            .builder("module", KoreNames.KOIN_MODULE, KModifier.PUBLIC)
            .initializer(moduleOf(chunks.singleOrNull().orEmpty(), includes))
            .build()

        return FileSpec
            .builder(hint.type)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                if (stateEncoders.isNotEmpty()) {
                    addImport("kotlinx.serialization", "encodeToString")
                }
            }.addAnnotation(internalApiOptIn)
            .addType(
                TypeSpec
                    .objectBuilder(hint.type)
                    .addAnnotation(hintAnnotation(hint))
                    .apply {
                        if (registerDestinations) {
                            addProperty(
                                PropertySpec
                                    .builder("destinationRegistry", DestinationGenerator.registry)
                                    .addModifiers(KModifier.INTERNAL)
                                    .delegate(CodeBlock.of("lazy { %L }", DestinationGenerator.appRegistry(hint)))
                                    .build(),
                            )
                        }
                        if (registerDriver) {
                            addProperty(
                                PropertySpec
                                    .builder("koreSpec", STRING, KModifier.INTERNAL)
                                    .getter(
                                        FunSpec
                                            .getterBuilder()
                                            .addStatement("return %L", KoreSpecGenerator.appJson(hint, true))
                                            .build(),
                                    ).build(),
                            )
                        }
                        parts.forEach(::addProperty)
                    }.addProperty(localModule)
                    .build(),
            ).build()
    }

    fun export(
        entryPoint: EntryPointSpec?,
        appPackage: String?,
        hint: ModuleHint,
        included: List<ModuleHint>,
        generateStart: Boolean = true,
        navigationAvailable: Boolean = false,
        legacyApp: EntryPointSpec.App? = null,
        driverAvailable: Boolean = false,
    ): FileSpec {
        val entry = entryPoint?.entry
        val visibility = if (entryPoint?.isPublic == false ||
            legacyApp != null
        ) {
            KModifier.INTERNAL
        } else {
            KModifier.PUBLIC
        }
        val property = if (entryPoint is EntryPointSpec.Feature) {
            PropertySpec
                .builder("koinModule", KoreNames.KOIN_MODULE, visibility)
                .getter(FunSpec.getterBuilder().addStatement("return %L", moduleReference(hint)).build())
        } else {
            val name = if (entry == null) "koreModules" else "koinModules"
            PropertySpec
                .builder(name, LIST.parameterizedBy(KoreNames.KOIN_MODULE), visibility)
                .getter(
                    FunSpec
                        .getterBuilder()
                        .addCode(
                            appModules(hint, legacyApp ?: entryPoint as? EntryPointSpec.App, included),
                        ).build(),
                )
        }
        if (entry != null) {
            property.receiver(entry)
        }
        val packageName = entry?.packageName ?: requireNotNull(appPackage)
        val fileName = entry?.simpleNames?.joinToString("")?.plus("Koin") ?: "KoreModules"
        return FileSpec
            .builder(packageName, fileName)
            .addFileComment(GENERATED_FILE_COMMENT)
            .addProperty(property.build())
            .apply {
                if (entryPoint !is EntryPointSpec.Feature) {
                    if (navigationAvailable) {
                        addProperty(
                            PropertySpec
                                .builder("koreDestinationRegistry", DestinationGenerator.registry, visibility)
                                .apply {
                                    if (entry != null) {
                                        receiver(entry)
                                    }
                                }.addKdoc("Registro de destinos de la app y sus módulos transitivos.")
                                .getter(
                                    FunSpec
                                        .getterBuilder()
                                        .addStatement("return %T.destinationRegistry", hint.type)
                                        .build(),
                                ).build(),
                        )
                    }
                    addProperty(
                        PropertySpec
                            .builder("koreSpec", STRING, visibility)
                            .apply {
                                if (entry != null) {
                                    receiver(entry)
                                }
                            }.addKdoc("Kore spec en JSON de la app y los módulos que carga.")
                            .addAnnotation(
                                AnnotationSpec
                                    .builder(KoreNames.OPT_IN)
                                    .addMember("%T::class", KoreNames.KORE_INTERNAL_API)
                                    .build(),
                            ).getter(
                                FunSpec
                                    .getterBuilder()
                                    .addStatement(
                                        "return %L",
                                        if (driverAvailable) {
                                            CodeBlock.of("%T.koreSpec", hint.type)
                                        } else {
                                            KoreSpecGenerator.appJson(hint, navigationAvailable)
                                        },
                                    ).build(),
                            ).build(),
                    )
                    addFunction(
                        FunSpec
                            .builder("koreSpecToJson")
                            .addModifiers(visibility)
                            .apply {
                                if (entry != null) {
                                    receiver(entry)
                                }
                            }.addKdoc("Devuelve el JSON del Kore spec para guardarlo o compartirlo.")
                            .returns(STRING)
                            .addStatement("return koreSpec")
                            .build(),
                    )
                }
                if (entry == null && generateStart) {
                    addFunction(
                        FunSpec
                            .builder("startKore")
                            .addKdoc(
                                "Aplica la configuración de Koin (logger, allowOverride, " +
                                    "androidContext y propiedades) antes de cargar\n" +
                                    "[koreModules]. Los módulos adicionales de config " +
                                    "también se cargan primero. Si comparten una clave\n" +
                                    "con Kore, gana la definición de Kore " +
                                    "o falla el arranque con allowOverride(false). Para reemplazarla,\n" +
                                    "usa loadKoinModules(…) después de startKore() " +
                                    "o arranca manualmente con startKoin y carga el reemplazo al final.\n",
                            ).addParameter("config", KoreNames.KOIN_APP_DECLARATION)
                            .returns(KoreNames.KOIN_APPLICATION)
                            .beginControlFlow("return %M", KoreNames.KOIN_START)
                            .addStatement("config()")
                            .addStatement("modules(koreModules)")
                            .endControlFlow()
                            .build(),
                    )
                    addFunction(
                        FunSpec
                            .builder("startKore")
                            .returns(KoreNames.KOIN_APPLICATION)
                            .addStatement("return startKore {}")
                            .build(),
                    )
                }
            }.build()
    }

    private fun hintAnnotation(hint: ModuleHint): AnnotationSpec = AnnotationSpec
        .builder(KoreNames.MODULE_HINT)
        .addMember("id = %S", hint.id)
        .addMember("includes = %L", annotationArray(hint.includes))
        .apply {
            if (hint.httpClients.isNotEmpty()) {
                addMember("httpClients = %L", annotationArray(hint.httpClients.map { it.name.orEmpty() }))
                addMember("httpClientsBy = %L", annotationArray(hint.httpClients.map { it.origin }))
            }
            if (hint.remoteClients.isNotEmpty()) {
                addMember("remoteClients = %L", annotationArray(hint.remoteClients.map { it.client.orEmpty() }))
                addMember("remoteClientsBy = %L", annotationArray(hint.remoteClients.map { it.contract }))
                addMember("remoteClientModules = %L", annotationArray(hint.remoteClients.map { it.module }))
            }
            hint.featureEntry?.let { addMember("featureEntry = %S", it) }
            if (hint.hasSpec) {
                addMember("hasSpec = true")
            }
            if (hint.navigationKeys.isNotEmpty()) {
                addMember("navigationKeys = %L", annotationArray(hint.navigationKeys))
            }
            if (hint.navigationBindings.isNotEmpty()) {
                addMember("navigationBindingKeys = %L", annotationArray(hint.navigationBindings.map { it.key }))
                addMember(
                    "navigationImplementations = %L",
                    annotationArray(hint.navigationBindings.map { it.implementation }),
                )
                addMember(
                    "navigationBindingModules = %L",
                    annotationArray(hint.navigationBindings.map { it.module }),
                )
            }
            if (hint.requiredNavigationKeys.isNotEmpty()) {
                addMember("requiredNavigationKeys = %L", annotationArray(hint.requiredNavigationKeys))
            }
            if (hint.hasDestinations) {
                addMember("hasDestinations = true")
            }
            if (hint.destinations.isNotEmpty()) {
                addMember("destinationModules = %L", annotationArray(hint.destinations.map { it.module }))
                addMember("destinationRoutes = %L", annotationArray(hint.destinations.map { it.route }))
                addMember("destinationTypes = %L", annotationArray(hint.destinations.map { it.serialName }))
            }
        }.build()

    private fun moduleReference(hint: ModuleHint): CodeBlock = CodeBlock.of("%T.module", hint.type)

    private fun moduleOf(
        definitions: List<CodeBlock>,
        includes: List<CodeBlock> = emptyList(),
    ): CodeBlock = if (definitions.isEmpty() &&
        includes.isEmpty()
    ) {
        CodeBlock.of("%M {}", KoreNames.KOIN_MODULE_DSL)
    } else {
        CodeBlock
            .builder()
            .beginControlFlow("%M", KoreNames.KOIN_MODULE_DSL)
            .apply {
                if (includes.isNotEmpty()) {
                    addStatement("includes(${includes.joinToString { "%L" }})", *includes.toTypedArray())
                }
                definitions.forEach(::add)
            }.endControlFlow()
            .build()
    }

    private fun clientDefinition(instance: ClientInstanceSpec): CodeBlock {
        val builder = CodeBlock.builder()
        if (instance.name == null) {
            builder.add("single<%T> { ", KoreNames.HTTP_CLIENT)
        } else {
            builder.add("single<%T>(%M(%S)) { ", KoreNames.HTTP_CLIENT, KoreNames.KOIN_NAMED, instance.name)
        }
        builder.add("%M(", instance.function)
        if (instance.params.isNotEmpty()) {
            builder
                .add("\n")
                .indent()
                .indent()
                .add(arguments(instance.params))
                .unindent()
                .unindent()
        }
        builder.add(") }")
        builder.add(" %M { it?.close() }", KoreNames.KOIN_ON_CLOSE)
        return builder.add("\n").build()
    }

    private fun definitionsOf(specs: List<DefinitionSpec>): List<CodeBlock> =
        specs.sortedBy { it.creation.qualifiedName }.map(::definition)

    private fun definition(spec: DefinitionSpec): CodeBlock {
        val builder = CodeBlock.builder().add("%L", spec.kind.dsl)
        val creation = spec.creation
        if (creation !is DefinitionSpec.Creation.Constructor || spec.type != creation.type) {
            builder.add("<%T>", spec.type)
        }
        if (spec.name != null) {
            builder.add("(%M(%S))", KoreNames.KOIN_NAMED, spec.name)
        }
        builder.add(" { ")
        spec.queued?.let { builder.add("%T(", it.type) }
        when (creation) {
            is DefinitionSpec.Creation.Constructor -> builder.add("%T(", creation.type)
            is DefinitionSpec.Creation.Function -> builder.add("%M(", creation.member)
        }
        if (spec.params.isNotEmpty()) {
            builder
                .add("\n")
                .indent()
                .indent()
                .add(arguments(spec.params))
                .unindent()
                .unindent()
        }
        builder.add(")")
        if (spec.queued != null) {
            builder.add(", get())")
        }
        builder.add(" }")
        // Cada bind devuelve la definición tipada por el supertipo. Conserva el tipo original para el siguiente.
        spec.binds.dropLast(1).forEach { builder.add(".also { it %M %T::class }", KoreNames.KOIN_BIND, it) }
        spec.binds.lastOrNull()?.let { builder.add(" %M %T::class", KoreNames.KOIN_BIND, it) }
        return builder.add("\n").build()
    }

    /** Los argumentos pedidos a Koin, por nombre y uno por línea: `get()`, `get(named("x"))` o `getOrNull()`. */
    private fun arguments(params: List<InjectedParamSpec>): CodeBlock {
        val builder = CodeBlock.builder()
        params.forEach { param ->
            val getter = if (param.nullable) "getOrNull" else "get"
            if (param.qualifier == null) {
                builder.add("%N = $getter(),\n", param.name)
            } else {
                builder.add("%N = $getter(%M(%S)),\n", param.name, KoreNames.KOIN_NAMED, param.qualifier)
            }
        }
        return builder.build()
    }

    private fun viewModelDefinition(
        viewModel: ViewModelSpec,
        encodeState: Boolean,
    ): CodeBlock {
        val dispatch = MemberName(viewModel.viewModel.packageName, viewModel.dispatchFunctionName)
        return CodeBlock
            .builder()
            .beginControlFlow("%M", KoreNames.KOIN_VIEW_MODEL_DSL)
            .add("%T(", viewModel.viewModel)
            .apply {
                if (viewModel.constructorParams.isNotEmpty()) {
                    add("\n").indent().add(arguments(viewModel.constructorParams)).unindent()
                }
            }.add(")")
            .add(".also { viewModel -> viewModel.%N", KoreNames.BIND_KORE_INTENTS)
            .apply {
                if (viewModel.dispatchable) {
                    add("(%M, ", MemberName(viewModel.viewModel.packageName, viewModel.decoderName))
                } else {
                    add("(null, ")
                }
                val intents = viewModel.actions.map { it.intent }.distinct()
                if (intents.isEmpty()) {
                    add("{ false })")
                } else {
                    add("{ result -> ")
                    intents.forEachIndexed { index, intent ->
                        if (index != 0) {
                            add(" || ")
                        }
                        add("result is %T", intent)
                    }
                    add(" })")
                }
            }.add(" { intent -> %M(viewModel, intent) } }", dispatch)
            .apply {
                if (encodeState) {
                    add(
                        // Con los valores por defecto, el agente ve el estado completo y no un objeto vacío.
                        ".also { val stateJson = %T { encodeDefaults = true }; " +
                            "it.bindDriverState { state -> stateJson.encodeToString(state) } }",
                        ClassName("kotlinx.serialization.json", "Json"),
                    )
                }
            }.add("\n")
            .endControlFlow()
            .build()
    }

    private fun appModules(
        hint: ModuleHint,
        app: EntryPointSpec.App?,
        included: List<ModuleHint>,
    ): CodeBlock {
        val builder = CodeBlock
            .builder()
            .add("return listOf(\n")
            .indent()
            .add("%L,\n", moduleReference(hint))
        app?.subModules.orEmpty().forEach { subModule ->
            builder.add("%T().%M,\n", subModule, MemberName(subModule.packageName, "koinModule"))
        }
        included.forEach { builder.add("%L,\n", moduleReference(it)) }
        return builder.unindent().add(")\n").build()
    }
}
