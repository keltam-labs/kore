package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compila las capas con KSP y comprueba el registro generado en Koin. */
@OptIn(ExperimentalCompilerApi::class)
class LayersProcessorTest {
    @Test
    fun givenContextProviders_whenRegistering_thenRejectsSingleAndFactory() {
        val result =
            compile(
                feature(
                    """
            context(label: String)
            @Single fun text(): String = label
            context(label: String)
            @Factory fun size(): Int = label.length
        """,
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] @Single app.products.text no admite parámetros de contexto")
        assertContains(result.messages, "[Kore] @Factory app.products.size no admite parámetros de contexto")
    }

    @Test
    fun givenEmptyAndNamedQualifiers_whenInjecting_thenMatchesKoinRegistrations() {
        val result =
            compile(
                feature(
                    """
            @Single(name = "") fun text(): String = "base"
            @Factory(name = "") fun count(): Int = 4
            @Factory(name = "") fun flag(): Boolean = true
            @Single(name = "other") fun other(): String = "extra"
            @Factory class Values(
                val text: String,
                @Named("") val count: Int,
                val flag: Boolean,
                @Named("other") val other: String,
            )
            object Check {
                fun run(): String {
                    val app = koinApplication { modules(ProductsKore().koinModule) }
                    try {
                        return with(app.koin.get<Values>()) { text + count + flag + other }
                    } finally {
                        app.close()
                    }
                }
            }
        """,
                ),
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals("base4trueextra", result.run("app.products.Check"))
    }

    @Test
    fun givenBlankQualifiers_whenRegistering_thenRejectsEachAnnotation() {
        val result =
            compile(
                feature(
                    """
            @Single(name = " ") class Service
            @Factory(name = "  ") fun count(): Int = 4
            @Factory class Values(@Named(" ") val text: String)
        """,
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        for (annotation in listOf("@Single", "@Factory", "@Named")) {
            assertContains(
                result.messages,
                "[Kore] $annotation: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre",
            )
        }
    }

    @Test
    fun givenBlankNamedDefault_whenRegisteringFunction_thenReportsInvalidQualifier() {
        assertError(
            "@Named: el nombre no puede quedar en blanco",
            feature(
                """
            @Single fun count(@Named(" ") text: String = ""): Int = text.length
        """,
            ),
        )
    }

    @Test
    fun givenLayeredFeature_whenKoinStarts_thenResolvesEveryRegistration() {
        val result = compile(
            feature(
                """
                interface ProductRepository { fun product(): String }
                interface Clock
                interface Marker
                @Single(name = "utc", binds = [Clock::class, Marker::class])
                class SystemClock : Clock, Marker

                @Single fun baseUrl(): String = "products"

                class Request(val url: String)
                @Factory(name = "products")
                fun request(baseUrl: String): Request = Request(baseUrl)

                @DataSource
                annotation class CacheDS
                @CacheDS class ProductCacheDS

                @RemoteDS
                class ProductRemoteDS(@Named("products") private val request: Request) {
                    fun product(): String = request.url
                }

                @Repository
                class ProductRepositoryImpl(
                    private val remote: ProductRemoteDS,
                    private val cache: ProductCacheDS,
                ) : ProductRepository, Marker {
                    override fun product(): String = remote.product()
                }

                class GetProductParams(val id: Int)
                class GetProductResult(val product: String)

                @UseCase
                class GetProductUC(
                    private val products: ProductRepository,
                    private val label: Int = 7,
                ) {
                    operator fun invoke(params: GetProductParams): Result<GetProductResult> =
                        Result.success(GetProductResult(products.product() + params.id + label))
                    class Failure
                    companion object
                }

                object Check {
                    fun run(): String {
                        val application = koinApplication { modules(ProductsKore().koinModule) }
                        try {
                            val koin = application.koin
                            val clock = koin.get<SystemClock>(named("utc"))
                            check(clock === koin.get<SystemClock>(named("utc")))
                            check(clock === koin.get<Clock>(named("utc")))
                            check(clock === koin.get<Marker>(named("utc")))
                            check(koin.getOrNull<SystemClock>() == null)
                            val repository = koin.get<ProductRepository>()
                            check(repository is ProductRepositoryImpl)
                            check(repository !== koin.get<ProductRepository>())
                            check(koin.getOrNull<ProductRepositoryImpl>() == null)
                            check(koin.get<Request>(named("products")) !== koin.get<Request>(named("products")))
                            check(koin.get<ProductRemoteDS>() !== koin.get<ProductRemoteDS>())
                            check(koin.get<ProductCacheDS>() !== koin.get<ProductCacheDS>())
                            val getProduct = koin.get<GetProductUC>()
                            check(getProduct !== koin.get<GetProductUC>())
                            return getProduct(GetProductParams(2)).getOrThrow().product
                        } finally {
                            application.close()
                        }
                    }
                }
                """,
            ),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals("products27", result.run("app.products.Check"))
    }

    @Test
    fun givenDataSourceAnnotationFromClasspath_whenProcessed_thenRegistersTheClass() {
        val library = compile(
            SourceFile.kotlin(
                "CacheDS.kt",
                """
                package lib
                @com.keltam.kore.DataSource
                @Retention(AnnotationRetention.BINARY)
                annotation class CacheDS
                """,
            ),
            options = mapOf("kore.moduleId" to ":data-source-annotations"),
        )
        assertEquals(ExitCode.OK, library.exitCode, library.messages)

        val result = compile(
            feature("@lib.CacheDS class ProductCacheDS"),
            classpath = listOf(library.outputDirectory),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(
            result.generatedFilesByName().getValue("KoreModule_app_x002eproducts_x002eProductsKore.kt"),
            "factory { ProductCacheDS() }",
        )
    }

    @Test
    fun givenUseCaseWithInheritedMembersAndNestedTypes_whenProcessed_thenAcceptsThem() {
        val result = compile(
            feature(
                """
                open class Parent { fun helper() = Unit }
                @UseCase class WorkUC : Parent() {
                    class Input
                    class Output
                    operator fun invoke(input: Input, ignored: List<Parent>): List<Output> = emptyList()
                }
                """,
            ),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenRegistrationOnObject_thenRequiresConcreteClass() =
        assertError("@Single app.products.Value debe ser una clase concreta", feature("@Single object Value"))

    @Test
    fun givenGenericLayerClass_thenRejectsIt() = assertError(
        "@RemoteDS app.products.ProductRemoteDS no puede ser genérica ni inner",
        feature("@RemoteDS class ProductRemoteDS<T>"),
    )

    @Test
    fun givenPrivateClass_thenRejectsIt() =
        assertError("@Single app.products.Value debe ser pública o internal", feature("@Single private class Value"))

    @Test
    fun givenOnlySecondaryConstructor_thenRequiresPrimaryConstructor() = assertError(
        "@Single app.products.Value necesita un constructor primario",
        feature("@Single class Value { constructor(x: Int) }"),
    )

    @Test
    fun givenPrivateConstructor_thenRejectsIt() = assertError(
        "El constructor de @Single app.products.Value debe ser público o internal",
        feature("@Single class Value private constructor()"),
    )

    @Test
    fun givenSuspendFunctionUseCase_thenAcceptsInheritedOperatorAndOverrides() {
        val result = compile(
            feature(
                """
                class LoadSessionParams
                class LoadSessionResult
                @UseCase class LoadSessionUC : suspend (LoadSessionParams) -> LoadSessionResult {
                    override suspend fun invoke(params: LoadSessionParams): LoadSessionResult = LoadSessionResult()
                    override fun toString(): String = "LoadSessionUC"
                }
                """,
            ),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenUseCaseReturningMisnamedSealedInterface_thenRejectsTheResult() = assertError(
        "@UseCase app.products.SaveUC: la clase de resultado SaveOutcome debe llamarse SaveResult",
        feature(
            """
                sealed interface SaveOutcome
                @UseCase class SaveUC { operator fun invoke(): SaveOutcome = error("Sin resultado") }
                """,
        ),
    )

    @Test
    fun givenUseCaseWithoutSuffix_thenRejectsItsName() = assertError(
        "@UseCase app.products.Read debe llamarse <Base>UC",
        feature("@UseCase class Read { operator fun invoke() {} }"),
    )

    @Test
    fun givenUseCaseWithTwoInvokes_thenRejectsItsSurface() = assertError(
        "@UseCase app.products.ReadUC debe declarar una sola función pública operator fun invoke",
        feature("@UseCase class ReadUC { operator fun invoke() {}; operator fun invoke(i: Int) {} }"),
    )

    @Test
    fun givenUseCaseWithInternalProperty_thenRejectsTheProperty() = assertError(
        "@UseCase app.products.ReadUC debe declarar como private el miembro id",
        feature("@UseCase class ReadUC(internal val id: Int) { operator fun invoke() {} }"),
    )

    @Test
    fun givenUseCaseWithTwoOwnParameters_thenRejectsTheirCount() = assertError(
        "@UseCase app.products.ReadUC admite a lo sumo un parámetro de invoke de una clase del mismo paquete",
        feature("class ReadParams; @UseCase class ReadUC { operator fun invoke(a: ReadParams, b: ReadParams) {} }"),
    )

    @Test
    fun givenUseCaseWithMisnamedParameterType_thenRejectsTheParameter() = assertError(
        "@UseCase app.products.ReadUC: la clase de parámetros Input debe llamarse ReadParams",
        feature("class Input; @UseCase class ReadUC { operator fun invoke(input: Input) {} }"),
    )

    @Test
    fun givenUseCaseWithMisnamedNestedReturnType_thenRejectsTheReturn() = assertError(
        "@UseCase app.products.ReadUC: la clase de resultado Output debe llamarse ReadResult",
        feature(
            "class Output; @UseCase class ReadUC { operator fun invoke(): Result<List<Output>> = Result.success(emptyList()) }",
        ),
    )

    @Test
    fun givenRepositoryWithoutSuffix_thenRejectsItsName() = assertError(
        "@Repository app.products.Products debe llamarse <Base>RepositoryImpl",
        feature("@Repository class Products"),
    )

    @Test
    fun givenRepositoryWithOnlyIndirectInterface_thenRejectsIt() = assertError(
        "@Repository app.products.ProductRepositoryImpl debe implementar directamente una única interfaz ProductRepository",
        feature(
            "interface ProductRepository; interface Child : ProductRepository; @Repository class ProductRepositoryImpl : Child",
        ),
    )

    @Test
    fun givenDataSourceWithTwoAnnotations_thenReportsBoth() = assertError(
        "app.products.ProductRemoteDS lleva más de una anotación de fuente de datos: @RemoteDS, @LocalDS",
        feature("@RemoteDS @LocalDS class ProductRemoteDS"),
    )

    @Test
    fun givenDataSourceWithoutMatchingSuffix_thenRejectsItsName() = assertError(
        "La fuente de datos app.products.Products debe terminar en RemoteDS",
        feature("@RemoteDS class Products"),
    )

    @Test
    fun givenUnusedDataSourceAnnotationWithoutSuffix_thenRejectsItsName() = assertError(
        "La anotación @DataSource app.products.Cache debe terminar en DS",
        feature(
            "@DataSource annotation class Cache",
            entry = "",
        ),
    )

    @Test
    fun givenBindOfUnrelatedType_thenRejectsTheBind() = assertError(
        "@Single app.products.Value: kotlin.String en binds debe ser un supertipo de la clase",
        feature("@Single(binds = [String::class]) class Value"),
    )

    @Test
    fun givenMemberFunctionRegistration_thenRequiresTopLevelFunction() = assertError(
        "@Factory app.products.Owner.create debe ser una función de primer nivel",
        feature("class Owner { @Factory fun create(): String = \"\" }"),
    )

    @Test
    fun givenPrivateRegisteredFunction_thenRejectsIt() = assertError(
        "@Factory app.products.create debe ser pública o internal",
        feature("@Factory private fun create(): String = \"\""),
    )

    @Test
    fun givenGenericExtensionRegistration_thenRejectsIt() = assertError(
        "@Factory app.products.create no puede ser de extensión ni genérica",
        feature("@Factory fun <T> T.create(): String = \"\""),
    )

    @Test
    fun givenSuspendRegistration_thenRejectsIt() = assertError(
        "@Factory app.products.create no puede ser suspend",
        feature("@Factory suspend fun create(): String = \"\""),
    )

    @Test
    fun givenBindsOnFunction_thenRejectsThem() = assertError(
        "@Single app.products.create no admite binds en una función",
        feature("@Single(binds = [CharSequence::class]) fun create(): String = \"\""),
    )

    @Test
    fun givenNullableOrUnitRegistration_thenRejectsTheReturnType() = assertError(
        "@Single app.products.create debe devolver un tipo resuelto, no nulo y distinto de Unit y Nothing",
        feature("@Single fun create(): String? = null\n@Factory fun unit(): Unit = Unit"),
    )

    @Test
    fun givenRegisteredFunctionWithUnannotatedOverload_thenRejectsIt() {
        for (annotation in listOf("Single", "Factory")) {
            assertError(
                "@$annotation app.products.create tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre",
                feature(
                    """
                    @$annotation fun create(value: String = "annotated"): String = value
                    fun create(): String = "unannotated"
                    """,
                ),
            )
        }
    }

    @Test
    fun givenRegisteredFunctionWithOverloadInDependency_thenRejectsIt() {
        val library = compile(
            SourceFile.kotlin("Library.kt", "package app.products\nfun create(): String = \"library\""),
            options = mapOf("kore.moduleId" to ":library"),
        )
        assertEquals(ExitCode.OK, library.exitCode, library.messages)

        assertError(
            "@Single app.products.create tiene sobrecargas",
            feature("@Single fun create(value: String = \"annotated\"): String = value"),
            classpath = listOf(library.outputDirectory),
        )
    }

    @Test
    fun givenRepositoryAndSingleReturningItsInterface_thenReportsBoth() {
        val result = compile(
            feature(
                """
                interface ProductRepository
                @Repository class ProductRepositoryImpl : ProductRepository
                @Single fun productRepository(): ProductRepository = ProductRepositoryImpl()
                """,
            ),
        )

        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        val conflict = "registran app.products.ProductRepository (sin name) en Koin: quedaría solo una"
        assertContains(
            result.messages,
            "[Kore] app.products.ProductRepositoryImpl y app.products.productRepository $conflict",
        )
        assertContains(
            result.messages,
            "[Kore] app.products.productRepository y app.products.ProductRepositoryImpl $conflict",
        )
        assertTrue(result.generatedFiles().isEmpty())
    }

    @Test
    fun givenDuplicateDefinitionThroughBindAndReturn_thenReportsEachAndGeneratesNothing() {
        val source = feature(
            """
            interface Clock
            @Single(name = "utc", binds = [Clock::class]) class SystemClock : Clock
            @Factory(name = "utc") fun clock(): Clock = SystemClock()
            """,
        )
        val result = compile(source)
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        val conflict = "registran app.products.Clock (con name = \"utc\") en Koin: quedaría solo una"
        assertContains(result.messages, "[Kore] app.products.SystemClock y app.products.clock $conflict")
        assertContains(result.messages, "[Kore] app.products.clock y app.products.SystemClock $conflict")
        assertTrue(result.generatedFiles().isEmpty())
    }

    @Test
    fun givenTwoRegistrationAnnotations_thenNamesBoth() = assertError(
        "app.products.ReadUC lleva más de una anotación de registro de Kore: @UseCase, @Single",
        feature("@UseCase @Single class ReadUC { operator fun invoke() {} }"),
    )

    @Test
    fun givenKoinSingleAndKoreFactory_thenReportsDoubleRegistration() = assertError(
        "app.products.Value tiene @Factory de Kore y @Single de Koin Annotations: quedaría registrada dos veces",
        feature("@org.koin.core.annotation.Single @Factory class Value"),
        SourceFile.kotlin("KoinSingle.kt", "package org.koin.core.annotation\nannotation class Single"),
    )

    @Test
    fun givenNewClassAndFunctionWithoutEntryPoint_thenReportsMissingId() {
        val source = feature(
            "@RemoteDS class ProductRemoteDS\n@Single fun create(): String = \"\"",
            entry = "",
        )
        assertError("Este módulo Gradle usa Kore pero no tiene punto de entrada", source)
        val result = compile(source)
        assertEquals(
            1,
            Regex(
                "\\[Kore] Este módulo Gradle usa Kore pero no tiene punto de entrada",
            ).findAll(result.messages).count(),
        )
        assertTrue(result.generatedFiles().isEmpty())
    }

    private fun feature(
        body: String,
        entry: String = "@KoreModule class ProductsKore",
    ): SourceFile = SourceFile.kotlin(
        "Products.kt",
        """
        package app.products

        import com.keltam.kore.*
        import org.koin.core.qualifier.named
        import org.koin.dsl.koinApplication

        $entry

        $body
        """,
    )
}
