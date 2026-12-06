package com.gucodero.kore.compiler.generator

import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.ApiSpec
import com.gucodero.kore.compiler.model.EntryPointSpec
import com.gucodero.kore.compiler.model.KtorfitInstanceSpec
import com.gucodero.kore.compiler.model.InjectedParamSpec
import com.gucodero.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec

/**
 * Genera, en el paquete del punto de entrada, el módulo de Koin del módulo Gradle:
 *
 * ```kotlin
 * @file:OptIn(KoreInternalApi::class)
 *
 * private val sessionsKoreModule: Module = module {
 *     single<Ktorfit> { apiKtorfit(httpClient = get()) }                                   // @KtorfitInstance
 *     single<Ktorfit>(named("auth")) { authKtorfit(httpClient = get()) }                   // @KtorfitInstance(name = "auth")
 *     single<SessionApi> { get<Ktorfit>(named("auth")).createSessionApi() }                // @Api(ktorfit = "auth")
 *     viewModel {
 *         SessionViewModel(
 *             savedStateHandle = get(),
 *             sessions = get(),
 *         ).also { viewModel -> viewModel.bindKoreIntents { intent -> dispatchSessionViewModelIntent(viewModel, intent) } }
 *     }
 * }
 *
 * public val SessionsKore.koinModule: Module get() = sessionsKoreModule                       // @KoreModule
 * public val AppKore.koinModules: List<Module> get() = listOf(appKoreModule, SessionsKore().koinModule)  // @Kore
 * ```
 *
 * El archivo declara `@OptIn(KoreInternalApi::class)` porque `bindKoreIntents` lo pide con nivel `ERROR`.
 */
internal object KoinModuleGenerator {

    /** Cuántas definiciones van en cada `module { }` generado. */
    const val DEFINITIONS_PER_MODULE = 50

    fun generate(
        entryPoint: EntryPointSpec,
        viewModels: List<ViewModelSpec>,
        ktorfitInstances: List<KtorfitInstanceSpec> = emptyList(),
        apis: List<ApiSpec> = emptyList(),
    ): FileSpec {
        val entry = entryPoint.entry
        val localName = entry.simpleNames.joinToString("").replaceFirstChar { it.lowercaseChar() } + "Module"

        val definitions = ktorfitInstances.sortedBy { it.name.orEmpty() }.map(::ktorfitDefinition) +
            apis.sortedBy { it.api.canonicalName }.map(::apiDefinition) +
            viewModels.sortedBy { it.viewModel.canonicalName }.map(::viewModelDefinition)
        val chunks = definitions.chunked(DEFINITIONS_PER_MODULE)

        // Un solo `module { }` con muchas definiciones puede pasar el límite de 64 KB por método de la JVM: con más de
        // un bloque, cada uno va en su propio módulo y el principal solo los incluye.
        val parts = if (chunks.size <= 1) {
            emptyList()
        } else {
            chunks.mapIndexed { index, chunk ->
                PropertySpec.builder("${localName}Part${index + 1}", KoreNames.KOIN_MODULE, KModifier.PRIVATE)
                    .initializer(moduleOf(chunk))
                    .build()
            }
        }
        val localModule = PropertySpec.builder(localName, KoreNames.KOIN_MODULE, KModifier.PRIVATE)
            .initializer(if (parts.isEmpty()) moduleOf(chunks.firstOrNull().orEmpty()) else moduleIncluding(parts))
            .build()

        val visibility = if (entryPoint.isPublic) KModifier.PUBLIC else KModifier.INTERNAL
        val exported = when (entryPoint) {
            is EntryPointSpec.Feature -> PropertySpec.builder("koinModule", KoreNames.KOIN_MODULE, visibility)
                .receiver(entry)
                .addKdoc("Generado por Kore: el módulo de Koin con los `@KoreModel` de este módulo Gradle.")
                .getter(FunSpec.getterBuilder().addStatement("return %N", localModule).build())
                .build()

            is EntryPointSpec.App -> PropertySpec.builder("koinModules", LIST.parameterizedBy(KoreNames.KOIN_MODULE), visibility)
                .receiver(entry)
                .addKdoc("Generado por Kore: el módulo de Koin de este módulo Gradle y el de cada `@KoreModule` listado en `@Kore`.")
                .getter(FunSpec.getterBuilder().addCode(appModules(localModule, entryPoint)).build())
                .build()
        }

        return FileSpec.builder(entry.packageName, "${entry.simpleNames.joinToString("")}Koin")
            .addFileComment(GENERATED_FILE_COMMENT)
            .addAnnotation(
                AnnotationSpec.builder(KoreNames.OPT_IN)
                    .useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                    .addMember("%T::class", KoreNames.KORE_INTERNAL_API)
                    .build()
            )
            .apply { parts.forEach(::addProperty) }
            .addProperty(localModule)
            .addProperty(exported)
            .build()
    }

    private fun moduleOf(definitions: List<CodeBlock>): CodeBlock =
        if (definitions.isEmpty()) CodeBlock.of("%M {}", KoreNames.KOIN_MODULE_DSL) else CodeBlock.builder()
            .beginControlFlow("%M", KoreNames.KOIN_MODULE_DSL)
            .apply { definitions.forEach(::add) }
            .endControlFlow()
            .build()

    private fun moduleIncluding(parts: List<PropertySpec>): CodeBlock =
        CodeBlock.builder()
            .beginControlFlow("%M", KoreNames.KOIN_MODULE_DSL)
            .addStatement("includes(${parts.joinToString { "%N" }})", *parts.toTypedArray())
            .endControlFlow()
            .build()

    private fun ktorfitDefinition(instance: KtorfitInstanceSpec): CodeBlock {
        val builder = CodeBlock.builder()
        if (instance.name == null) {
            builder.add("single<%T> { ", KoreNames.KTORFIT)
        } else {
            builder.add("single<%T>(%M(%S)) { ", KoreNames.KTORFIT, KoreNames.KOIN_NAMED, instance.name)
        }
        builder.add("%M(", instance.function)
        if (instance.params.isNotEmpty()) builder.add("\n").indent().indent().add(arguments(instance.params)).unindent().unindent()
        return builder.add(") }\n").build()
    }

    private fun apiDefinition(api: ApiSpec): CodeBlock =
        if (api.ktorfit == null) {
            CodeBlock.of("single<%T> { get<%T>().%M() }\n", api.api, KoreNames.KTORFIT, api.createFunction)
        } else {
            CodeBlock.of(
                "single<%T> { get<%T>(%M(%S)).%M() }\n",
                api.api, KoreNames.KTORFIT, KoreNames.KOIN_NAMED, api.ktorfit, api.createFunction,
            )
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

    private fun viewModelDefinition(viewModel: ViewModelSpec): CodeBlock {
        val dispatch = MemberName(viewModel.viewModel.packageName, viewModel.dispatchFunctionName)
        return CodeBlock.builder()
            .beginControlFlow("%M", KoreNames.KOIN_VIEW_MODEL_DSL)
            .add("%T(", viewModel.viewModel)
            .apply {
                if (viewModel.constructorParams.isNotEmpty()) {
                    add("\n").indent().add(arguments(viewModel.constructorParams)).unindent()
                }
            }
            .add(")")
            .add(
                ".also { viewModel -> viewModel.%N { intent -> %M(viewModel, intent) } }\n",
                KoreNames.BIND_KORE_INTENTS,
                dispatch,
            )
            .endControlFlow()
            .build()
    }

    private fun appModules(localModule: PropertySpec, app: EntryPointSpec.App): CodeBlock {
        val builder = CodeBlock.builder().add("return listOf(\n").indent().add("%N,\n", localModule)
        app.subModules.forEach { subModule ->
            builder.add("%T().%M,\n", subModule, MemberName(subModule.packageName, "koinModule"))
        }
        return builder.unindent().add(")\n").build()
    }
}
