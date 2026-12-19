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
        val definitions = httpClients.sortedBy { it.name.orEmpty() }.map(transform = ::clientDefinition) +
            definitionsOf(specs = generalDefinitions) +
            definitionsOf(specs = dataSources) +
            definitionsOf(specs = repositories) +
            definitionsOf(specs = useCases) +
            viewModels.sortedBy { it.viewModel.canonicalName }.map {
                viewModelDefinition(
                    viewModel = it,
                    encodeState = it.viewModel in stateEncoders,
                )
            }
        val navigation = if (registerDestinations) {
            listOf(
                element = CodeBlock.of(format = "single(createdAtStart = true) { destinationRegistry }\n"),
            )
        } else {
            emptyList()
        }
        val driver = if (registerDriver) {
            listOf(
                CodeBlock.of(
                    format = "single { %T() }\n",
                    KoreNames.KORE_NAVIGATION,
                ),
                CodeBlock.of(
                    format = "single { %T(get(), koreSpec, getOrNull<%T>()) }\n",
                    KoreNames.KORE_DRIVER,
                    KoreNames.KORE_DRIVER_POLICY,
                ),
            )
        } else {
            emptyList()
        }
        val chunks = (definitions + navigation + driver).chunked(size = DEFINITIONS_PER_MODULE)

        // Un solo `module { }` con muchas definiciones puede pasar el límite de 64 KB por método de la JVM: con más de
        // un bloque, cada uno va en su propio módulo y el principal solo los incluye.
        val parts = if (chunks.size <= 1) {
            emptyList()
        } else {
            chunks.mapIndexed { index, chunk ->
                PropertySpec
                    .builder(
                        name = "localModulePart${index + 1}",
                        type = KoreNames.KOIN_MODULE,
                        KModifier.PRIVATE,
                    ).initializer(codeBlock = moduleOf(definitions = chunk))
                    .build()
            }
        }
        val hasQueues = repositories.any { it.queued != null }
        val includes = parts.map {
            CodeBlock.of(
                format = "%N",
                it,
            )
        } + included.map { moduleReference(hint = it) } +
            if (hasQueues) {
                listOf(
                    element = CodeBlock.of(
                        format = "%M",
                        KoreNames.SYNC_MODULE,
                    ),
                )
            } else {
                emptyList()
            }
        val localModule = PropertySpec
            .builder(
                name = "module",
                type = KoreNames.KOIN_MODULE,
                KModifier.PUBLIC,
            ).initializer(
                codeBlock = moduleOf(
                    definitions = chunks.singleOrNull().orEmpty(),
                    includes = includes,
                ),
            ).build()

        return FileSpec
            .builder(className = hint.type)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .apply {
                if (stateEncoders.isNotEmpty()) {
                    addImport(
                        packageName = "kotlinx.serialization",
                        "encodeToString",
                    )
                }
            }.addAnnotation(annotationSpec = internalApiOptIn)
            .addType(
                typeSpec = TypeSpec
                    .objectBuilder(className = hint.type)
                    .addAnnotation(annotationSpec = hintAnnotation(hint = hint))
                    .apply {
                        if (registerDestinations) {
                            addProperty(
                                propertySpec = PropertySpec
                                    .builder(
                                        name = "destinationRegistry",
                                        type = DestinationGenerator.registry,
                                    ).addModifiers(KModifier.INTERNAL)
                                    .delegate(
                                        codeBlock = CodeBlock.of(
                                            format = "lazy { %L }",
                                            DestinationGenerator.appRegistry(hint = hint),
                                        ),
                                    ).build(),
                            )
                        }
                        if (registerDriver) {
                            addProperty(
                                propertySpec = PropertySpec
                                    .builder(
                                        name = "koreSpec",
                                        type = STRING,
                                        KModifier.INTERNAL,
                                    ).getter(
                                        getter = FunSpec
                                            .getterBuilder()
                                            .addStatement(
                                                format = "return %L",
                                                KoreSpecGenerator.appJson(
                                                    hint = hint,
                                                    navigationAvailable = true,
                                                ),
                                            ).build(),
                                    ).build(),
                            )
                        }
                        parts.forEach(action = ::addProperty)
                    }.addProperty(propertySpec = localModule)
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
                .builder(
                    name = "koinModule",
                    type = KoreNames.KOIN_MODULE,
                    visibility,
                ).getter(
                    getter = FunSpec
                        .getterBuilder()
                        .addStatement(
                            format = "return %L",
                            moduleReference(hint = hint),
                        ).build(),
                )
        } else {
            val name = if (entry == null) "koreModules" else "koinModules"
            PropertySpec
                .builder(
                    name = name,
                    type = LIST.parameterizedBy(KoreNames.KOIN_MODULE),
                    visibility,
                ).getter(
                    getter = FunSpec
                        .getterBuilder()
                        .addCode(
                            codeBlock = appModules(
                                hint = hint,
                                app = legacyApp ?: entryPoint as? EntryPointSpec.App,
                                included = included,
                            ),
                        ).build(),
                )
        }
        if (entry != null) {
            property.receiver(receiverType = entry)
        }
        val packageName = entry?.packageName ?: requireNotNull(value = appPackage)
        val fileName = entry?.simpleNames?.joinToString(separator = "")?.plus(other = "Koin") ?: "KoreModules"
        return FileSpec
            .builder(
                packageName = packageName,
                fileName = fileName,
            ).addFileComment(format = GENERATED_FILE_COMMENT)
            .addProperty(propertySpec = property.build())
            .apply {
                if (entryPoint !is EntryPointSpec.Feature) {
                    if (navigationAvailable) {
                        addProperty(
                            propertySpec = PropertySpec
                                .builder(
                                    name = "koreDestinationRegistry",
                                    type = DestinationGenerator.registry,
                                    visibility,
                                ).apply {
                                    if (entry != null) {
                                        receiver(receiverType = entry)
                                    }
                                }.addKdoc(format = "Registro de destinos de la app y sus módulos transitivos.")
                                .getter(
                                    getter = FunSpec
                                        .getterBuilder()
                                        .addStatement(
                                            format = "return %T.destinationRegistry",
                                            hint.type,
                                        ).build(),
                                ).build(),
                        )
                    }
                    addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = "koreSpec",
                                type = STRING,
                                visibility,
                            ).apply {
                                if (entry != null) {
                                    receiver(receiverType = entry)
                                }
                            }.addKdoc(format = "Kore spec en JSON de la app y los módulos que carga.")
                            .addAnnotation(
                                annotationSpec = AnnotationSpec
                                    .builder(type = KoreNames.OPT_IN)
                                    .addMember(
                                        format = "%T::class",
                                        KoreNames.KORE_INTERNAL_API,
                                    ).build(),
                            ).getter(
                                getter = FunSpec
                                    .getterBuilder()
                                    .addStatement(
                                        format = "return %L",
                                        if (driverAvailable) {
                                            CodeBlock.of(
                                                format = "%T.koreSpec",
                                                hint.type,
                                            )
                                        } else {
                                            KoreSpecGenerator.appJson(
                                                hint = hint,
                                                navigationAvailable = navigationAvailable,
                                            )
                                        },
                                    ).build(),
                            ).build(),
                    )
                    addFunction(
                        funSpec = FunSpec
                            .builder(name = "koreSpecToJson")
                            .addModifiers(visibility)
                            .apply {
                                if (entry != null) {
                                    receiver(receiverType = entry)
                                }
                            }.addKdoc(format = "Devuelve el JSON del Kore spec para guardarlo o compartirlo.")
                            .returns(returnType = STRING)
                            .addStatement(format = "return koreSpec")
                            .build(),
                    )
                }
                if (entry == null && generateStart) {
                    addFunction(
                        funSpec = FunSpec
                            .builder(name = "startKore")
                            .addKdoc(
                                format = "Aplica la configuración de Koin (logger, allowOverride, " +
                                    "androidContext y propiedades) antes de cargar\n" +
                                    "[koreModules]. Los módulos adicionales de config " +
                                    "también se cargan primero. Si comparten una clave\n" +
                                    "con Kore, gana la definición de Kore " +
                                    "o falla el arranque con allowOverride(false). Para reemplazarla,\n" +
                                    "usa loadKoinModules(…) después de startKore() " +
                                    "o arranca manualmente con startKoin y carga el reemplazo al final.\n",
                            ).addParameter(
                                name = "config",
                                type = KoreNames.KOIN_APP_DECLARATION,
                            ).returns(returnType = KoreNames.KOIN_APPLICATION)
                            .beginControlFlow(
                                controlFlow = "return %M",
                                KoreNames.KOIN_START,
                            ).addStatement(format = "config()")
                            .addStatement(format = "modules(koreModules)")
                            .endControlFlow()
                            .build(),
                    )
                    addFunction(
                        funSpec = FunSpec
                            .builder(name = "startKore")
                            .returns(returnType = KoreNames.KOIN_APPLICATION)
                            .addStatement(format = "return startKore {}")
                            .build(),
                    )
                }
            }.build()
    }

    private fun hintAnnotation(hint: ModuleHint): AnnotationSpec = AnnotationSpec
        .builder(type = KoreNames.MODULE_HINT)
        .addMember(
            format = "id = %S",
            hint.id,
        ).addMember(
            format = "includes = %L",
            annotationArray(values = hint.includes),
        ).apply {
            if (hint.httpClients.isNotEmpty()) {
                addMember(
                    format = "httpClients = %L",
                    annotationArray(values = hint.httpClients.map { it.name.orEmpty() }),
                )
                addMember(
                    format = "httpClientsBy = %L",
                    annotationArray(values = hint.httpClients.map { it.origin }),
                )
            }
            if (hint.remoteClients.isNotEmpty()) {
                addMember(
                    format = "remoteClients = %L",
                    annotationArray(values = hint.remoteClients.map { it.client.orEmpty() }),
                )
                addMember(
                    format = "remoteClientsBy = %L",
                    annotationArray(values = hint.remoteClients.map { it.contract }),
                )
                addMember(
                    format = "remoteClientModules = %L",
                    annotationArray(values = hint.remoteClients.map { it.module }),
                )
            }
            hint.featureEntry?.let {
                addMember(
                    format = "featureEntry = %S",
                    it,
                )
            }
            if (hint.hasSpec) {
                addMember(format = "hasSpec = true")
            }
            if (hint.navigationKeys.isNotEmpty()) {
                addMember(
                    format = "navigationKeys = %L",
                    annotationArray(values = hint.navigationKeys),
                )
            }
            if (hint.navigationBindings.isNotEmpty()) {
                addMember(
                    format = "navigationBindingKeys = %L",
                    annotationArray(values = hint.navigationBindings.map { it.key }),
                )
                addMember(
                    format = "navigationImplementations = %L",
                    annotationArray(values = hint.navigationBindings.map { it.implementation }),
                )
                addMember(
                    format = "navigationBindingModules = %L",
                    annotationArray(values = hint.navigationBindings.map { it.module }),
                )
            }
            if (hint.requiredNavigationKeys.isNotEmpty()) {
                addMember(
                    format = "requiredNavigationKeys = %L",
                    annotationArray(values = hint.requiredNavigationKeys),
                )
            }
            if (hint.hasDestinations) {
                addMember(format = "hasDestinations = true")
            }
            if (hint.destinations.isNotEmpty()) {
                addMember(
                    format = "destinationModules = %L",
                    annotationArray(values = hint.destinations.map { it.module }),
                )
                addMember(
                    format = "destinationRoutes = %L",
                    annotationArray(values = hint.destinations.map { it.route }),
                )
                addMember(
                    format = "destinationTypes = %L",
                    annotationArray(values = hint.destinations.map { it.serialName }),
                )
            }
        }.build()

    private fun moduleReference(hint: ModuleHint): CodeBlock = CodeBlock.of(
        format = "%T.module",
        hint.type,
    )

    private fun moduleOf(
        definitions: List<CodeBlock>,
        includes: List<CodeBlock> = emptyList(),
    ): CodeBlock = if (definitions.isEmpty() &&
        includes.isEmpty()
    ) {
        CodeBlock.of(
            format = "%M {}",
            KoreNames.KOIN_MODULE_DSL,
        )
    } else {
        CodeBlock
            .builder()
            .beginControlFlow(
                controlFlow = "%M",
                KoreNames.KOIN_MODULE_DSL,
            ).apply {
                if (includes.isNotEmpty()) {
                    addStatement(
                        format = "includes(${includes.joinToString { "%L" }})",
                        *includes.toTypedArray(),
                    )
                }
                definitions.forEach(action = ::add)
            }.endControlFlow()
            .build()
    }

    private fun clientDefinition(instance: ClientInstanceSpec): CodeBlock {
        val builder = CodeBlock.builder()
        if (instance.name == null) {
            builder.add(
                format = "single<%T> { ",
                KoreNames.HTTP_CLIENT,
            )
        } else {
            builder.add(
                format = "single<%T>(%M(%S)) { ",
                KoreNames.HTTP_CLIENT,
                KoreNames.KOIN_NAMED,
                instance.name,
            )
        }
        builder.add(
            format = "%M(",
            instance.function,
        )
        if (instance.params.isNotEmpty()) {
            builder
                .add(format = "\n")
                .indent()
                .indent()
                .add(codeBlock = arguments(params = instance.params))
                .unindent()
                .unindent()
        }
        builder.add(format = ") }")
        builder.add(
            format = " %M { it?.close() }",
            KoreNames.KOIN_ON_CLOSE,
        )
        return builder.add(format = "\n").build()
    }

    private fun definitionsOf(specs: List<DefinitionSpec>): List<CodeBlock> =
        specs.sortedBy { it.creation.qualifiedName }.map(transform = ::definition)

    private fun definition(spec: DefinitionSpec): CodeBlock {
        val builder = CodeBlock.builder().add(
            format = "%L",
            spec.kind.dsl,
        )
        val creation = spec.creation
        if (creation !is DefinitionSpec.Creation.Constructor || spec.type != creation.type) {
            builder.add(
                format = "<%T>",
                spec.type,
            )
        }
        if (spec.name != null) {
            builder.add(
                format = "(%M(%S))",
                KoreNames.KOIN_NAMED,
                spec.name,
            )
        }
        builder.add(format = " { ")
        spec.queued?.let {
            builder.add(
                format = "%T(",
                it.type,
            )
        }
        when (creation) {
            is DefinitionSpec.Creation.Constructor -> builder.add(
                format = "%T(",
                creation.type,
            )
            is DefinitionSpec.Creation.Function -> builder.add(
                format = "%M(",
                creation.member,
            )
        }
        if (spec.params.isNotEmpty()) {
            builder
                .add(format = "\n")
                .indent()
                .indent()
                .add(codeBlock = arguments(params = spec.params))
                .unindent()
                .unindent()
        }
        builder.add(format = ")")
        if (spec.queued != null) {
            builder.add(format = ", get())")
        }
        builder.add(format = " }")
        // Cada bind devuelve la definición tipada por el supertipo. Conserva el tipo original para el siguiente.
        spec.binds
            .dropLast(
                n = 1,
            ).forEach {
                builder.add(
                    format = ".also { it %M %T::class }",
                    KoreNames.KOIN_BIND,
                    it,
                )
            }
        spec.binds.lastOrNull()?.let {
            builder.add(
                format = " %M %T::class",
                KoreNames.KOIN_BIND,
                it,
            )
        }
        return builder.add(format = "\n").build()
    }

    /** Los argumentos pedidos a Koin, por nombre y uno por línea: `get()`, `get(named("x"))` o `getOrNull()`. */
    private fun arguments(params: List<InjectedParamSpec>): CodeBlock {
        val builder = CodeBlock.builder()
        params.forEach { param ->
            val getter = if (param.nullable) "getOrNull" else "get"
            if (param.qualifier == null) {
                builder.add(
                    format = "%N = $getter(),\n",
                    param.name,
                )
            } else {
                builder.add(
                    format = "%N = $getter(%M(%S)),\n",
                    param.name,
                    KoreNames.KOIN_NAMED,
                    param.qualifier,
                )
            }
        }
        return builder.build()
    }

    private fun viewModelDefinition(
        viewModel: ViewModelSpec,
        encodeState: Boolean,
    ): CodeBlock {
        val dispatch =
            MemberName(
                packageName = viewModel.viewModel.packageName,
                simpleName = viewModel.dispatchFunctionName,
            )
        return CodeBlock
            .builder()
            .beginControlFlow(
                controlFlow = "%M",
                KoreNames.KOIN_VIEW_MODEL_DSL,
            ).add(
                format = "%T(",
                viewModel.viewModel,
            ).apply {
                if (viewModel.constructorParams.isNotEmpty()) {
                    add(
                        format = "\n",
                    ).indent().add(codeBlock = arguments(params = viewModel.constructorParams)).unindent()
                }
            }.add(format = ")")
            .add(
                format = ".also { viewModel -> viewModel.%N",
                KoreNames.BIND_KORE_INTENTS,
            ).apply {
                if (viewModel.dispatchable) {
                    add(
                        format = "(%M, ",
                        MemberName(
                            packageName = viewModel.viewModel.packageName,
                            simpleName = viewModel.decoderName,
                        ),
                    )
                } else {
                    add(format = "(null, ")
                }
                val intents = viewModel.actions.map { it.intent }.distinct()
                if (intents.isEmpty()) {
                    add(format = "{ false })")
                } else {
                    add(format = "{ result -> ")
                    intents.forEachIndexed { index, intent ->
                        if (index != 0) {
                            add(format = " || ")
                        }
                        add(
                            format = "result is %T",
                            intent,
                        )
                    }
                    add(format = " })")
                }
            }.add(
                format = " { intent -> %M(viewModel, intent) } }",
                dispatch,
            ).apply {
                if (encodeState) {
                    add(
                        // Con los valores por defecto, el agente ve el estado completo y no un objeto vacío.
                        format = ".also { val stateJson = %T { encodeDefaults = true }; " +
                            "it.bindDriverState { state -> stateJson.encodeToString(state) } }",
                        ClassName(
                            packageName = "kotlinx.serialization.json",
                            "Json",
                        ),
                    )
                }
            }.add(format = "\n")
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
            .add(format = "return listOf(\n")
            .indent()
            .add(
                format = "%L,\n",
                moduleReference(hint = hint),
            )
        app?.subModules.orEmpty().forEach { subModule ->
            builder.add(
                format = "%T().%M,\n",
                subModule,
                MemberName(
                    packageName = subModule.packageName,
                    simpleName = "koinModule",
                ),
            )
        }
        included.forEach {
            builder.add(
                format = "%L,\n",
                moduleReference(hint = it),
            )
        }
        return builder.unindent().add(format = ")\n").build()
    }
}
