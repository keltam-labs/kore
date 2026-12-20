package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

@OptIn(ExperimentalCompilerApi::class)
class RemoteDataSourceProcessorTest {
    @Test
    fun givenHttpContractAndMappers_whenResolvedFromKoin_thenSendsRequestsAndMapsResults() {
        val result = compile(
            source(
                body = """
                @KoreModule class NotesModule

                @HttpClientInstance("notes")
                fun notesClient(clients: Clients): HttpClient = clients.notes
                class Clients(val notes: HttpClient)

                typealias NoteResult = NetworkOutput<Note>
                typealias PageResult<T> = Output<Page<T>, NetworkError>
                @RemoteDS(client = "notes")
                interface NotesRemoteDS {
                    @Get("notes/{id}")
                    @Headers("Accept: application/json", "X-Static: a:b")
                    suspend fun note(
                        @Path id: String,
                        @Query("tag") tags: Iterable<String?>?,
                        @Query omitted: String?,
                        @Header("X-Token") token: String?,
                        @Header absent: String?,
                    ): NoteResult

                    @Get("notes") suspend fun notes(): NetworkOutput<List<Note>>
                    @Get("page") suspend fun page(): PageResult<Note>
                    @Post("notes") suspend fun create(@Body draft: Draft): NetworkOutput<Note>
                    @Put("notes") suspend fun replace(@Body plain: Plain): NetworkOutput<Plain>
                    @Post("dto") suspend fun dto(@Body value: Raw): NetworkOutput<DraftDto>
                    @Post("nullable") suspend fun nullable(@Body draft: Draft?): NetworkOutput<Note?>
                    @Post("echo") suspend fun echo(@Body text: String): NetworkOutput<String>
                    @Post("bytes") suspend fun bytes(@Body bytes: ByteArray): NetworkOutput<ByteArray>
                    @Get("kinds") suspend fun kinds(): NetworkOutput<Map<String, Set<Kind>>>

                    suspend fun suspendHelper() = "suspend"
                    @Get("/ignored") fun helper() = "helper"

                    @Patch("notes") suspend fun patch(): NetworkOutput<Unit>
                    @Delete suspend fun remove(@Url url: String): NetworkOutput<Unit>
                    @Get("missing") suspend fun missing(): NetworkOutput<Note>
                    @Get("invalid") suspend fun invalid(): NetworkOutput<Note>
                    @Get("cancelled") suspend fun cancelled(): NetworkOutput<Note>
                }

                enum class Kind { FIRST }
                object Nested {
                    @RemoteDS(client = "notes")
                    interface NotesRemoteDS {
                        @Get("notes") suspend fun notes(): NetworkOutput<List<Note>>
                    }
                }

                object Check {
                    fun run(): String = runBlocking {
                        val headers = headersOf(HttpHeaders.ContentType, "application/json")
                        val fake = fakeHttpClient(expectSuccess = false) { request ->
                            val path = request.url.encodedPath
                            when (request.method to path) {
                                HttpMethod.Get to "/api/notes/a%2Fb%20%252F%3A" -> {
                                    check(request.url.host == "example.test")
                                    check(request.url.parameters.getAll("tag") == listOf("a & b", "c"))
                                    check("omitted" !in request.url.parameters.names())
                                    check(request.headers["X-Token"] == "token" && request.headers["absent"] == null)
                                    check(request.headers["Accept"] == "application/json")
                                    check(request.headers["X-Static"] == "a:b")
                                    respond("{\"text\":\"one\"}", headers = headers)
                                }
                                HttpMethod.Get to "/api/notes" ->
                                    respond("[{\"text\":\"one\"},{\"text\":\"two\"}]", headers = headers)
                                HttpMethod.Get to "/api/page" ->
                                    respond("{\"item\":{\"text\":\"one\"}}", headers = headers)
                                HttpMethod.Post to "/api/notes" -> {
                                    check(request.body.contentType == ContentType.Application.Json)
                                    check(request.body.toByteArray().decodeToString() == "{\"text\":\"draft\"}")
                                    respond("{\"text\":\"created\"}", headers = headers)
                                }
                                HttpMethod.Put to "/api/notes" -> {
                                    check(request.body.toByteArray().decodeToString() == "{\"id\":5}")
                                    respond("{\"id\":6}", headers = headers)
                                }
                                HttpMethod.Post to "/api/dto" -> {
                                    check(request.body.toByteArray().decodeToString() == "{\"text\":\"raw\"}")
                                    respond("{\"text\":\"unchanged\"}", headers = headers)
                                }
                                HttpMethod.Post to "/api/nullable" -> {
                                    val text = request.body.toByteArray().decodeToString()
                                    check(text == "null" || text == "{\"text\":\"draft\"}")
                                    respond(text, headers = headers)
                                }
                                HttpMethod.Post to "/api/echo" -> {
                                    check(request.body.contentType == ContentType.Application.Json)
                                    val text = request.body.toByteArray().decodeToString()
                                    check(text == "\"quoted \\\"value\\\"\"")
                                    respond(text, headers = headers)
                                }
                                HttpMethod.Post to "/api/bytes" -> {
                                    val text = request.body.toByteArray().decodeToString()
                                    check(text == "[1,-2]")
                                    respond(text, headers = headers)
                                }
                                HttpMethod.Get to "/api/kinds" -> respond("{\"notes\":[\"FIRST\"]}", headers = headers)
                                HttpMethod.Patch to "/api/notes" -> respond("not JSON", headers = headers)
                                HttpMethod.Delete to "/elsewhere" -> {
                                    check(request.url.host == "other.test" && request.url.parameters["x"] == "y")
                                    respond("", HttpStatusCode.NoContent)
                                }
                                HttpMethod.Get to "/api/missing" -> respond("missing", HttpStatusCode.NotFound)
                                HttpMethod.Get to "/api/invalid" -> respond("{\"text\":\"invalid\"}", headers = headers)
                                HttpMethod.Get to "/api/cancelled" -> respond("{\"text\":\"cancelled\"}", headers = headers)
                                else -> error("Unexpected request: " + request.method + " " + request.url)
                            }
                        }
                        val client = fake.config {
                            defaultRequest { url("https://example.test/api/") }
                        }
                        var errors = 0
                        val application = koinApplication {
                            allowOverride(false)
                            modules(NotesModule().koinModule, module {
                                single { Clients(client) }
                                single<NetworkErrorMapper> {
                                    NetworkErrorMapper { error ->
                                        errors++
                                        if (error is NetworkError.Http) error.copy(body = error.body.uppercase()) else error
                                    }
                                }
                            })
                        }
                        try {
                            val remote = application.koin.get<NotesRemoteDS>()
                            check(remote !== application.koin.get<NotesRemoteDS>())
                            check(remote.note("a/b %2F:", listOf("a & b", null, "c"), null, "token", null) == Output.Success(Note("ONE")))
                            check(remote.notes() == Output.Success(listOf(Note("ONE"), Note("TWO"))))
                            check(remote.page() == Output.Success(Page(Note("ONE"))))
                            check(remote.create(Draft(" draft ")) == Output.Success(Note("CREATED")))
                            check(remote.replace(Plain(5)) == Output.Success(Plain(6)))
                            check(remote.dto(Raw(" raw ")) == Output.Success(DraftDto("unchanged")))
                            check(remote.nullable(null) == Output.Success(null))
                            check(remote.nullable(Draft(" draft ")) == Output.Success(Note("DRAFT")))
                            check(remote.echo("quoted \"value\"") == Output.Success("quoted \"value\""))
                            val bytes = remote.bytes(byteArrayOf(1, -2)) as Output.Success
                            check(bytes.data.contentEquals(byteArrayOf(1, -2)))
                            check(remote.kinds() == Output.Success(mapOf("notes" to setOf(Kind.FIRST))))
                            check(remote.helper() == "helper" && remote.suspendHelper() == "suspend")
                            check(application.koin.get<Nested.NotesRemoteDS>().notes() == remote.notes())
                            check(remote.patch() == Output.Success(Unit))
                            check(remote.remove("https://other.test/elsewhere?x=y") == Output.Success(Unit))
                            val http = (remote.missing() as Output.Failure).error as NetworkError.Http
                            check(http.code == 404 && http.body == "MISSING")
                            val mapping = (remote.invalid() as Output.Failure).error as NetworkError.Serialization
                            check(mapping.cause is IllegalStateException && mapping.cause.message == "mapper")
                            val body = (remote.create(Draft("")) as Output.Failure).error as NetworkError.Serialization
                            check(body.cause is IllegalArgumentException)
                            try {
                                remote.cancelled()
                                error("Cancellation did not propagate")
                            } catch (_: CancellationException) {
                                check(errors == 3)
                            }
                            "ok"
                        } finally {
                            application.close()
                            client.close()
                            fake.close()
                        }
                    }
                }
            """,
            ),
            source(
                body = """
                @Serializable data class Note(val text: String)
                data class Draft(val text: String)
                data class Other(val id: Int)
                data class Page<T>(val item: T)
                @Serializable data class NoteDto(val text: String)
                @Serializable data class DraftDto(val text: String)
                @Serializable data class OtherDto(val id: Int)
                @Serializable data class PageDto<T>(val item: T)
                @Serializable data class Plain(val id: Int)
                @Serializable data class Raw(val text: String)
                @DtoMapper internal fun NoteDto.toNote(): Note {
                    if (text == "cancelled") throw CancellationException("mapper")
                    check(text != "invalid") { "mapper" }
                    return Note(text.uppercase())
                }
                @DtoMapper fun Raw.toNoteDto(): NoteDto = NoteDto(text.trim())
                @DtoMapper fun Plain.toOther(): Other = error("non-serializable return type")
                @DtoMapper fun PageDto<NoteDto>.toPage(): Page<Note> = Page(item.toNote())
                @JvmName("toOtherPage")
                @DtoMapper fun PageDto<OtherDto>.toPage(): Page<Other> = Page(Other(item.id))
                @DtoMapper fun Draft.toDraftDto(): DraftDto {
                    require(text.isNotBlank())
                    return DraftDto(text.trim())
                }
            """,
                file = "Mappers.kt",
            ),
            configure = { compilerPluginRegistrars = listOf(element = SerializationComponentRegistrar()) },
        )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val generated = result.generatedFilesByName()
        assertContains(
            charSequence = generated.getValue(key = "NotesRemoteDSImpl.kt"),
            other = "internal class NotesRemoteDSImpl",
        )
        assertContains(
            charSequence = generated.getValue(key = "Nested_NotesRemoteDSImpl.kt"),
            other = "internal class Nested_NotesRemoteDSImpl",
        )
        assertContains(
            charSequence = generated.values.joinToString(separator = "\n"),
            other = "factory<NotesRemoteDS>",
        )
        assertContains(
            charSequence = generated.values.joinToString(separator = "\n"),
            other = "client = get(named(\"notes\"))",
        )
        assertEquals(
            expected = "ok",
            actual = result.run(className = "notes.Check"),
        )
    }

    @Test
    fun givenInvalidHttpContracts_whenProcessed_thenReportsEachRule() {
        val result =
            compile(
                source(
                    body = """
            @RemoteDS interface Invalid {
                @Get("x") suspend fun get(): NetworkOutput<Unit>
            }
            @RemoteDS interface FieldsRemoteDS { val value: Int }
            @RemoteDS(client = "notes") class ClassRemoteDS
            @RemoteDS(client = "") class ExplicitDefaultRemoteDS
            @RemoteDS interface BrokenRemoteDS {
                @Get("x") fun sync(): NetworkOutput<Unit>
                suspend fun missing(): NetworkOutput<Unit>
                @Get("x") @Post("x") suspend fun twoMethods(): NetworkOutput<Unit>
                @Get("x") suspend fun result(): String
                @Get("x") suspend fun wrongError(): Output<String, Int>
                @Get("x/{id}") suspend fun missingPath(): NetworkOutput<Unit>
                @Get("x") suspend fun extraPath(@Path id: String): NetworkOutput<Unit>
                @Get("x/{id}") suspend fun nullablePath(@Path id: String?): NetworkOutput<Unit>
                @Get("x/{id}") suspend fun duplicatePath(@Path id: String, @Path("id") other: String): NetworkOutput<Unit>
                @Get("/x") suspend fun absolutePath(): NetworkOutput<Unit>
                @Get("x/{id") suspend fun malformedPath(): NetworkOutput<Unit>
                @Post("x") suspend fun twoBodies(@Body x: String, @Body y: String): NetworkOutput<Unit>
                @Get("x") suspend fun getBody(@Body x: String): NetworkOutput<Unit>
                @Delete("x") suspend fun deleteBody(@Body x: String): NetworkOutput<Unit>
                @Get("x") suspend fun noBinding(x: String): NetworkOutput<Unit>
                @Get("x") suspend fun conflicting(@Query @Header x: String): NetworkOutput<Unit>
                @Get("x") suspend fun twoUrls(@Url x: String, @Url y: String): NetworkOutput<Unit>
                @Get("x") suspend fun urlAndPath(@Url x: String): NetworkOutput<Unit>
                @Get suspend fun emptyPath(): NetworkOutput<Unit>
                @Get suspend fun wrongUrlType(@Url x: Int): NetworkOutput<Unit>
                @Get("x") suspend fun dynamicHeader(@Header("If Match") x: String): NetworkOutput<Unit>
                @Get("x") @Headers("no separator") suspend fun headers(): NetworkOutput<Unit>
                @Get("x") suspend fun unserializable(): NetworkOutput<Plain>
                @Post("x") suspend fun unserializableBody(@Body input: Plain): NetworkOutput<Unit>
            }
            class Plain
        """,
                ),
                options = featureOptions,
            )

        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        for ((function, message) in mapOf(
            "sync" to "must be suspend",
            "missing" to "requires exactly one HTTP method annotation",
            "twoMethods" to "requires exactly one HTTP method annotation",
            "result" to "must return NetworkOutput<T>",
            "wrongError" to "must return NetworkOutput<T>",
            "missingPath" to "has placeholders without @Path: id",
            "extraPath" to "has @Path parameters without placeholders: id",
            "nullablePath" to "@Path requires a non-null parameter",
            "duplicatePath" to "repeats a @Path name",
            "absolutePath" to "requires a path relative to the base URL without a leading /",
            "malformedPath" to "requires a relative HTTP path with {name} placeholders",
            "twoBodies" to "allows only one @Body",
            "getBody" to "@Get does not support @Body",
            "deleteBody" to "@Delete does not support @Body",
            "noBinding" to "parameter x requires exactly one HTTP parameter annotation",
            "conflicting" to "parameter x requires exactly one HTTP parameter annotation",
            "twoUrls" to "allows only one @Url",
            "urlAndPath" to "@Url requires an empty path",
            "emptyPath" to "an empty path requires @Url",
            "wrongUrlType" to "@Url requires a non-null String or Url",
            "dynamicHeader" to "@Header has an invalid name",
            "headers" to "has a malformed @Headers entry",
            "unserializable" to "requires a serializable response",
            "unserializableBody" to "requires a serializable @Body",
        )) {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] @RemoteDS notes.BrokenRemoteDS.$function $message",
            )
        }
        assertContains(
            charSequence = result.messages,
            other = "@RemoteDS notes.Invalid must be named <Base>RemoteDS",
        )
        assertContains(
            charSequence = result.messages,
            other = "@RemoteDS notes.FieldsRemoteDS does not support properties",
        )
        assertContains(
            charSequence = result.messages,
            other = "@RemoteDS notes.ClassRemoteDS only supports client on an interface",
        )
        assertContains(
            charSequence = result.messages,
            other = "@RemoteDS notes.ExplicitDefaultRemoteDS only supports client on an interface",
        )
        assertContains(
            charSequence = result.messages,
            other = "fun PlainDto.toPlain(): notes.Plain",
        )
        assertContains(
            charSequence = result.messages,
            other = "fun notes.Plain.toPlainDto(): PlainDto",
        )
    }

    @Test
    fun givenInvalidAndAmbiguousDtoMappers_whenProcessed_thenReportsExpectedNamesAndCandidates() {
        val result =
            compile(
                source(
                    body = """
            class Note
            @Serializable class BodyData
            @Serializable class First
            @Serializable class Second
            @DtoMapper fun First.toNote(): Note = Note()
            @DtoMapper fun Second.toNote(): Note = Note()
            @DtoMapper fun First.toBodyData(): BodyData = BodyData()
            @DtoMapper fun First.toSecond(): Second = Second()
            @DtoMapper fun Second.wrong(): BodyData = BodyData()
            @DtoMapper fun missingReceiver(): Int = 0
            @DtoMapper private fun String.toInt(): Int = 0
            @DtoMapper fun String.toLong(unused: Int): Long = 0
            @DtoMapper suspend fun String.toBoolean(): Boolean = false
            @DtoMapper fun <T> T.toString(): String = ""
            class Container { @DtoMapper fun String.toChar(): Char = 'a' }
            fun enclosing() { @DtoMapper fun String.toByte(): Byte = 0 }
            @RemoteDS interface BrokenRemoteDS {
                @Get("x") suspend fun read(): NetworkOutput<List<Note>>
                @Post("x") suspend fun write(@Body value: First): NetworkOutput<Unit>
            }
        """,
                ),
                options = featureOptions,
            )

        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "@DtoMapper notes.wrong must be named toBodyData",
        )
        for (name in listOf("missingReceiver", "toInt", "toLong", "toBoolean", "toString", "Container.toChar")) {
            assertContains(
                charSequence = result.messages,
                other = "@DtoMapper notes.$name must be a public or internal top-level extension",
            )
        }
        assertContains(
            charSequence = result.messages,
            other = "@DtoMapper toByte must be a public or internal top-level extension",
        )
        assertContains(
            charSequence = result.messages,
            other = "read has an ambiguous response @DtoMapper: ",
        )
        assertContains(
            charSequence = result.messages,
            other = "notes.toNote (notes.First): notes.Note",
        )
        assertContains(
            charSequence = result.messages,
            other = "notes.toNote (notes.Second): notes.Note",
        )
        assertContains(
            charSequence = result.messages,
            other = "write has an ambiguous request body @DtoMapper",
        )
    }

    @Test
    fun givenNamedClientInAFeatureContract_whenCompilingApp_thenValidatesAgainstLoadedModules() {
        val feature =
            compile(
                source(
                    body = """
            @RemoteDS(client = "notes")
            interface NotesRemoteDS { @Get("notes") suspend fun notes(): NetworkOutput<List<Int>> }
            @RemoteDS
            interface DefaultRemoteDS { @Get("notes") suspend fun notes(): NetworkOutput<Unit> }
        """,
                ),
                options = featureOptions,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )

        val options = mapOf("kore.app" to "true", "kore.package" to "app")
        val missing = compile(
            source(
                body = "",
                pkg = "app",
            ),
            classpath = listOf(element = feature.outputDirectory),
            options = options,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = missing.exitCode,
            message = missing.messages,
        )
        assertContains(
            charSequence = missing.messages,
            other = "@RemoteDS notes.NotesRemoteDS requests the HttpClient named \"notes\"",
        )

        assertContains(
            charSequence = missing.messages,
            other = "@RemoteDS notes.DefaultRemoteDS requests the default HttpClient",
        )

        val available = compile(
            source(
                body = """
                @HttpClientInstance("notes") fun client(): HttpClient = error("no client")
                @HttpClientInstance fun defaultClient(): HttpClient = error("no client")
            """,
                pkg = "app",
            ),
            classpath = listOf(element = feature.outputDirectory),
            options = options,
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = available.exitCode,
            message = available.messages,
        )
    }

    @Test
    fun givenLegacyManifestWithRemoteRequirement_whenCompilingApp_thenReportsMissingClient() {
        val feature =
            compile(
                source(
                    body = """
            class NotesModule
            val NotesModule.koinModule get() = module {}
            @OptIn(KoreInternalApi::class)
            @KoreManifest
            @HttpClientManifest(provided = [], required = [""], requiredBy = ["notes.NotesRemoteDS"])
            class NotesModuleManifest
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        assertError(
            expected = "@RemoteDS notes.NotesRemoteDS requests the default HttpClient",
            source(
                body = "@Kore(modules = [notes.NotesModule::class]) class App",
                pkg = "app",
            ),
            classpath = listOf(element = feature.outputDirectory),
        )
    }

    @Test
    fun givenModuleWithoutNetworking_whenProcessingRemoteInterface_thenSuggestsPluginOption() {
        val classpath = System
            .getProperty("java.class.path")
            .split(File.pathSeparator)
            .filterNot { "kore-networking" in it }
            .map(transform = ::File)
        val result = compile(
            SourceFile.kotlin(
                name = "Contract.kt",
                contents = """
                package notes
                import com.keltam.kore.RemoteDS
                @RemoteDS interface NotesRemoteDS { suspend fun notes(): Unit }
                """.trimIndent(),
            ),
            classpath = classpath,
            inheritClassPath = false,
            options = featureOptions,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "@RemoteDS notes.NotesRemoteDS needs kore-networking. Enable networking()",
        )
    }

    private val featureOptions = mapOf(pair = "kore.moduleId" to ":notes")

    private fun source(
        body: String,
        file: String = "Notes.kt",
        pkg: String = "notes",
    ): SourceFile = SourceFile.kotlin(
        name = file,
        contents = """
            package $pkg

            import com.keltam.kore.*
            import com.keltam.kore.networking.*
            import com.keltam.kore.output.Output
            import io.ktor.client.HttpClient
            import io.ktor.client.engine.mock.respond
            import io.ktor.client.engine.mock.toByteArray
            import io.ktor.client.plugins.defaultRequest
            import io.ktor.http.ContentType
            import io.ktor.http.HttpHeaders
            import io.ktor.http.HttpMethod
            import io.ktor.http.HttpStatusCode
            import io.ktor.http.encodedPath
            import io.ktor.http.headersOf
            import com.keltam.kore.test.fakeHttpClient
            import kotlinx.coroutines.CancellationException
            import kotlinx.coroutines.runBlocking
            import kotlinx.serialization.Serializable
            import org.koin.dsl.koinApplication
            import org.koin.dsl.module

            ${body.trimIndent()}
        """.trimIndent(),
    )
}
