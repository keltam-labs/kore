package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Compiles layers with KSP and checks the generated Koin registration. */
@OptIn(ExperimentalCompilerApi::class)
class LayersProcessorTest {
    @Test
    fun givenContextProviders_whenRegistering_thenRejectsSingleAndFactory() {
        val result =
            compile(
                feature(
                    body = """
            context(label: String)
            @Single fun text(): String = label
            context(label: String)
            @Factory fun size(): Int = label.length
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @Single app.products.text does not support context parameters",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @Factory app.products.size does not support context parameters",
        )
    }

    @Test
    fun givenEmptyAndNamedQualifiers_whenInjecting_thenMatchesKoinRegistrations() {
        val result =
            compile(
                feature(
                    body = """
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
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertEquals(
            expected = "base4trueextra",
            actual = result.run(className = "app.products.Check"),
        )
    }

    @Test
    fun givenBlankQualifiers_whenRegistering_thenRejectsEachAnnotation() {
        val result =
            compile(
                feature(
                    body = """
            @Single(name = " ") class Service
            @Factory(name = "  ") fun count(): Int = 4
            @Factory class Values(@Named(" ") val text: String)
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        for (annotation in listOf("@Single", "@Factory", "@Named")) {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] $annotation: the name cannot be blank. Omit it for an unnamed registration",
            )
        }
    }

    @Test
    fun givenBlankNamedDefault_whenRegisteringFunction_thenReportsInvalidQualifier() {
        assertError(
            expected = "@Named: the name cannot be blank",
            feature(
                body = """
            @Single fun count(@Named(" ") text: String = ""): Int = text.length
        """,
            ),
        )
    }

    @Test
    fun givenLayeredFeature_whenKoinStarts_thenResolvesEveryRegistration() {
        val result = compile(
            feature(
                body = """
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
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertEquals(
            expected = "products27",
            actual = result.run(className = "app.products.Check"),
        )
    }

    @Test
    fun givenDataSourceAnnotationFromClasspath_whenProcessed_thenRegistersTheClass() {
        val library = compile(
            SourceFile.kotlin(
                name = "CacheDS.kt",
                contents = """
                package lib
                @com.keltam.kore.DataSource
                @Retention(AnnotationRetention.BINARY)
                annotation class CacheDS
                """,
            ),
            options = mapOf(pair = "kore.moduleId" to ":data-source-annotations"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = library.exitCode,
            message = library.messages,
        )

        val result = compile(
            feature(body = "@lib.CacheDS class ProductCacheDS"),
            classpath = listOf(element = library.outputDirectory),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(
                key = "KoreModule_app_x002eproducts_x002eProductsKore.kt",
            ),
            other = "factory { ProductCacheDS() }",
        )
    }

    @Test
    fun givenUseCaseWithInheritedMembersAndNestedTypes_whenProcessed_thenAcceptsThem() {
        val result = compile(
            feature(
                body = """
                open class Parent { fun helper() = Unit }
                @UseCase class WorkUC : Parent() {
                    class Input
                    class Output
                    operator fun invoke(input: Input, ignored: List<Parent>): List<Output> = emptyList()
                }
                """,
            ),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
    }

    @Test
    fun givenRegistrationOnObject_thenRequiresConcreteClass() = assertError(
        expected = "@Single app.products.Value must be a concrete class",
        feature(body = "@Single object Value"),
    )

    @Test
    fun givenGenericLayerClass_thenRejectsIt() = assertError(
        expected = "@RemoteDS app.products.ProductRemoteDS cannot be generic or inner",
        feature(body = "@RemoteDS class ProductRemoteDS<T>"),
    )

    @Test
    fun givenPrivateClass_thenRejectsIt() = assertError(
        expected = "@Single app.products.Value must be public or internal",
        feature(body = "@Single private class Value"),
    )

    @Test
    fun givenOnlySecondaryConstructor_thenRequiresPrimaryConstructor() = assertError(
        expected = "@Single app.products.Value needs a primary constructor",
        feature(body = "@Single class Value { constructor(x: Int) }"),
    )

    @Test
    fun givenPrivateConstructor_thenRejectsIt() = assertError(
        expected = "The constructor of @Single app.products.Value must be public or internal",
        feature(body = "@Single class Value private constructor()"),
    )

    @Test
    fun givenSuspendFunctionUseCase_thenAcceptsInheritedOperatorAndOverrides() {
        val result = compile(
            feature(
                body = """
                class LoadSessionParams
                class LoadSessionResult
                @UseCase class LoadSessionUC : suspend (LoadSessionParams) -> LoadSessionResult {
                    override suspend fun invoke(params: LoadSessionParams): LoadSessionResult = LoadSessionResult()
                    override fun toString(): String = "LoadSessionUC"
                }
                """,
            ),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
    }

    @Test
    fun givenUseCaseReturningMisnamedSealedInterface_thenRejectsTheResult() = assertError(
        expected = "@UseCase app.products.SaveUC: result class SaveOutcome must be named SaveResult",
        feature(
            body = """
                sealed interface SaveOutcome
                @UseCase class SaveUC { operator fun invoke(): SaveOutcome = error("No result") }
                """,
        ),
    )

    @Test
    fun givenUseCaseWithoutSuffix_thenRejectsItsName() = assertError(
        expected = "@UseCase app.products.Read must be named <Base>UC",
        feature(body = "@UseCase class Read { operator fun invoke() {} }"),
    )

    @Test
    fun givenUseCaseWithTwoInvokes_thenRejectsItsSurface() = assertError(
        expected = "@UseCase app.products.ReadUC must declare exactly one public operator fun invoke",
        feature(body = "@UseCase class ReadUC { operator fun invoke() {}; operator fun invoke(i: Int) {} }"),
    )

    @Test
    fun givenUseCaseWithInternalProperty_thenRejectsTheProperty() = assertError(
        expected = "@UseCase app.products.ReadUC must declare member id as private",
        feature(body = "@UseCase class ReadUC(internal val id: Int) { operator fun invoke() {} }"),
    )

    @Test
    fun givenUseCaseWithTwoOwnParameters_thenRejectsTheirCount() = assertError(
        expected = "@UseCase app.products.ReadUC allows at most " +
            "one invoke parameter whose class is in the same package",
        feature(
            body = "class ReadParams; @UseCase class ReadUC { operator fun invoke(a: ReadParams, b: ReadParams) {} }",
        ),
    )

    @Test
    fun givenUseCaseWithMisnamedParameterType_thenRejectsTheParameter() = assertError(
        expected = "@UseCase app.products.ReadUC: parameter class Input must be named ReadParams",
        feature(body = "class Input; @UseCase class ReadUC { operator fun invoke(input: Input) {} }"),
    )

    @Test
    fun givenUseCaseWithMisnamedNestedReturnType_thenRejectsTheReturn() = assertError(
        expected = "@UseCase app.products.ReadUC: result class Output must be named ReadResult",
        feature(
            body = "class Output; @UseCase class ReadUC { " +
                "operator fun invoke(): Result<List<Output>> = Result.success(emptyList()) }",
        ),
    )

    @Test
    fun givenRepositoryWithoutSuffix_thenRejectsItsName() = assertError(
        expected = "@Repository app.products.Products must be named <Base>RepositoryImpl",
        feature(body = "@Repository class Products"),
    )

    @Test
    fun givenRepositoryWithOnlyIndirectInterface_thenRejectsIt() = assertError(
        expected = "@Repository app.products.ProductRepositoryImpl must directly implement " +
            "exactly one ProductRepository interface",
        feature(
            body = "interface ProductRepository; interface Child : ProductRepository; " +
                "@Repository class ProductRepositoryImpl : Child",
        ),
    )

    @Test
    fun givenDataSourceWithTwoAnnotations_thenReportsBoth() = assertError(
        expected = "app.products.ProductRemoteDS has multiple data source annotations: @RemoteDS, @LocalDS",
        feature(body = "@RemoteDS @LocalDS class ProductRemoteDS"),
    )

    @Test
    fun givenDataSourceWithoutMatchingSuffix_thenRejectsItsName() = assertError(
        expected = "Data source app.products.Products must end in RemoteDS",
        feature(body = "@RemoteDS class Products"),
    )

    @Test
    fun givenUnusedDataSourceAnnotationWithoutSuffix_thenRejectsItsName() = assertError(
        expected = "The @DataSource annotation app.products.Cache must end in DS",
        feature(
            body = "@DataSource annotation class Cache",
            entry = "",
        ),
    )

    @Test
    fun givenBindOfUnrelatedType_thenRejectsTheBind() = assertError(
        expected = "@Single app.products.Value: kotlin.String in binds must be a supertype of the class",
        feature(body = "@Single(binds = [String::class]) class Value"),
    )

    @Test
    fun givenMemberFunctionRegistration_thenRequiresTopLevelFunction() = assertError(
        expected = "@Factory app.products.Owner.create must be a top-level function",
        feature(body = "class Owner { @Factory fun create(): String = \"\" }"),
    )

    @Test
    fun givenPrivateRegisteredFunction_thenRejectsIt() = assertError(
        expected = "@Factory app.products.create must be public or internal",
        feature(body = "@Factory private fun create(): String = \"\""),
    )

    @Test
    fun givenGenericExtensionRegistration_thenRejectsIt() = assertError(
        expected = "@Factory app.products.create cannot be an extension or generic",
        feature(body = "@Factory fun <T> T.create(): String = \"\""),
    )

    @Test
    fun givenSuspendRegistration_thenRejectsIt() = assertError(
        expected = "@Factory app.products.create cannot be suspend",
        feature(body = "@Factory suspend fun create(): String = \"\""),
    )

    @Test
    fun givenBindsOnFunction_thenRejectsThem() = assertError(
        expected = "@Single app.products.create does not support binds on a function",
        feature(body = "@Single(binds = [CharSequence::class]) fun create(): String = \"\""),
    )

    @Test
    fun givenNullableOrUnitRegistration_thenRejectsTheReturnType() = assertError(
        expected = "@Single app.products.create must return a resolved, non-null type other than Unit or Nothing",
        feature(body = "@Single fun create(): String? = null\n@Factory fun unit(): Unit = Unit"),
    )

    @Test
    fun givenRegisteredFunctionWithUnannotatedOverload_thenRejectsIt() {
        for (annotation in listOf("Single", "Factory")) {
            assertError(
                expected = "@$annotation app.products.create is overloaded. Kore calls it by name " +
                    "and cannot select the annotated overload. Rename it",
                feature(
                    body = """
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
            SourceFile.kotlin(
                name = "Library.kt",
                contents = "package app.products\nfun create(): String = \"library\"",
            ),
            options = mapOf(pair = "kore.moduleId" to ":library"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = library.exitCode,
            message = library.messages,
        )

        assertError(
            expected = "@Single app.products.create is overloaded",
            feature(body = "@Single fun create(value: String = \"annotated\"): String = value"),
            classpath = listOf(element = library.outputDirectory),
        )
    }

    @Test
    fun givenRepositoryAndSingleReturningItsInterface_thenReportsBoth() {
        val result = compile(
            feature(
                body = """
                interface ProductRepository
                @Repository class ProductRepositoryImpl : ProductRepository
                @Single fun productRepository(): ProductRepository = ProductRepositoryImpl()
                """,
            ),
        )

        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        val conflict = "register app.products.ProductRepository (without a name) in Koin. " +
            "Only one registration would remain"
        assertContains(
            charSequence = result.messages,
            other = "[Kore] app.products.ProductRepositoryImpl and app.products.productRepository $conflict",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] app.products.productRepository and app.products.ProductRepositoryImpl $conflict",
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenDuplicateDefinitionThroughBindAndReturn_thenReportsEachAndGeneratesNothing() {
        val source = feature(
            body = """
            interface Clock
            @Single(name = "utc", binds = [Clock::class]) class SystemClock : Clock
            @Factory(name = "utc") fun clock(): Clock = SystemClock()
            """,
        )
        val result = compile(source)
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        val conflict = "register app.products.Clock (with name = \"utc\") in Koin. Only one registration would remain"
        assertContains(
            charSequence = result.messages,
            other = "[Kore] app.products.SystemClock and app.products.clock $conflict",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] app.products.clock and app.products.SystemClock $conflict",
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenTwoRegistrationAnnotations_thenNamesBoth() = assertError(
        expected = "app.products.ReadUC has multiple Kore registration annotations: @UseCase, @Single",
        feature(body = "@UseCase @Single class ReadUC { operator fun invoke() {} }"),
    )

    @Test
    fun givenKoinSingleAndKoreFactory_thenReportsDoubleRegistration() = assertError(
        expected = "app.products.Value has Kore's @Factory and Koin Annotations' @Single, " +
            "which would register it twice",
        feature(body = "@org.koin.core.annotation.Single @Factory class Value"),
        SourceFile.kotlin(
            name = "KoinSingle.kt",
            contents = "package org.koin.core.annotation\nannotation class Single",
        ),
    )

    @Test
    fun givenNewClassAndFunctionWithoutEntryPoint_thenReportsMissingId() {
        val source = feature(
            body = "@RemoteDS class ProductRemoteDS\n@Single fun create(): String = \"\"",
            entry = "",
        )
        assertError(
            expected = "This Gradle module uses Kore but has no entry point",
            source,
        )
        val result = compile(source)
        assertEquals(
            expected = 1,
            actual = Regex(
                pattern = "\\[Kore] This Gradle module uses Kore but has no entry point",
            ).findAll(input = result.messages).count(),
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    private fun feature(
        body: String,
        entry: String = "@KoreModule class ProductsKore",
    ): SourceFile = SourceFile.kotlin(
        name = "Products.kt",
        contents = """
        package app.products

        import com.keltam.kore.*
        import org.koin.core.qualifier.named
        import org.koin.dsl.koinApplication

        $entry

        $body
        """,
    )
}
