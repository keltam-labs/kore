package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class)
class QueuedRepositoryProcessorTest {
    @Test
    fun givenVarargBeforeRequiredParameters_whenCallingWrapper_thenForwardsAllArguments() {
        val result =
            compile(
                source(
                    """
            interface NotesRepository {
                suspend fun save(vararg ids: Int, force: Boolean, label: String): String
            }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(vararg ids: Int, force: Boolean, label: String): String =
                    ids.joinToString() + "/" + force + "/" + label
            }
            object Check {
                @OptIn(com.keltam.kore.KoreInternalApi::class)
                fun run(): String = kotlinx.coroutines.runBlocking {
                    NotesRepositoryQueued(NotesRepositoryImpl(), CallQueues()).save(2, 7, force = true, label = "ok")
                }
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals("2, 7/true/ok", result.run("notes.Check"))
    }

    @Test
    fun givenQueuedRepository_whenProcessed_thenGeneratesSignaturesKeysAndRegistration() {
        val result =
            compile(
                source(
                    """
            private object Mutations
            typealias Stream<T> = Flow<T>
            typealias NoteId = String
            interface NotesFlow<T> : Stream<T>
            interface Parent<A> { suspend fun inherited(value: A): A }
            interface NotesRepository : Parent<String?> {
                suspend fun sync()
                suspend fun save(id: String)
                suspend fun save(id: String, revision: Int?)
                suspend fun remove(id: String)
                suspend fun refresh(id: NoteId)
                suspend fun aggregate(vararg numbers: Int): Int
                suspend fun arrays(vararg values: Array<String>): Int
                suspend fun <T : Number> convert(value: T): T
                suspend fun <T : CharSequence> convert(value: T): T
                suspend fun <T> echo(value: T): T where T : CharSequence, T : Comparable<T>
                suspend fun parallel()
                suspend fun stream(): StateFlow<Int>
                suspend fun genericStream(): NotesFlow<Int>
                suspend fun <T : Stream<Int>> boundedStream(): T
                fun label(): String
            }

            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun inherited(value: String?): String? = value
                override suspend fun sync() {}
                override suspend fun save(@QueueKey key: String) {}
                override suspend fun save(@QueueKey id: String, @QueueKey revision: Int?) {}
                @SharedQueue(Mutations::class)
                override suspend fun remove(@QueueKey id: String) {}
                @SharedQueue(Mutations::class)
                override suspend fun refresh(@QueueKey id: NoteId) {}
                override suspend fun aggregate(vararg numbers: Int): Int = numbers.sum()
                override suspend fun arrays(vararg values: Array<String>): Int = values.size
                override suspend fun <T : Number> convert(value: T): T = value
                override suspend fun <T : CharSequence> convert(value: T): T = value
                override suspend fun <T> echo(value: T): T where T : CharSequence, T : Comparable<T> = value
                @Concurrent override suspend fun parallel() {}
                override suspend fun stream(): StateFlow<Int> = MutableStateFlow(0)
                override suspend fun genericStream(): NotesFlow<Int> = error("Sin flujo")
                override suspend fun <T : Stream<Int>> boundedStream(): T = error("Sin flujo")
                override fun label(): String = "notas"
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val files = result.generatedFilesByName()
        val wrapper = files.getValue("NotesRepositoryQueued.kt")
        assertContains(wrapper, "NotesRepository by impl")
        assertContains(wrapper, "notes.NotesRepository#sync()")
        assertContains(wrapper, "notes.NotesRepository#save(kotlin.String)")
        assertContains(wrapper, "notes.NotesRepository#save(kotlin.String,kotlin.Int?)")
        assertContains(wrapper, "notes.NotesRepository#inherited(kotlin.String?)")
        assertContains(wrapper, "shared:notes.Mutations")
        assertContains(wrapper, ", id, revision)")
        assertContains(wrapper, ", id)")
        assertContains(wrapper, "vararg numbers: Int")
        assertContains(wrapper, "aggregate(*numbers)")
        assertContains(wrapper, "vararg values: Array<String>")
        assertContains(wrapper, "#convert(T)<T:kotlin.Number>")
        assertContains(wrapper, "#convert(T)<T:kotlin.CharSequence>")
        assertContains(wrapper, "echo<T>(`value`)")
        for (direct in listOf("parallel", "stream", "genericStream", "boundedStream", "label")) {
            assertFalse("fun $direct(" in wrapper)
        }
        val module = files.values.single { "factory<NotesRepository>" in it }
        assertContains(module, "NotesRepositoryQueued(NotesRepositoryImpl(), get())")
        assertContains(module.substringAfter("includes(").substringBefore(")"), "koreSyncModule")
    }

    @Test
    fun givenDirectFunctionsOnly_thenRegistersImplementationWithoutWrapper() {
        val result =
            compile(
                source(
                    """
            interface NotesRepository { suspend fun sync() }
            @Concurrent @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun sync() {}
            }

            interface ParallelRepository { suspend fun sync() }
            @Repository class ParallelRepositoryImpl : ParallelRepository {
                @Concurrent override suspend fun sync() {}
            }

            interface LogRepository {
                suspend fun stream(): SharedFlow<Int>
                fun label(): String
            }
            @Repository class LogRepositoryImpl : LogRepository {
                override suspend fun stream(): SharedFlow<Int> = MutableSharedFlow()
                override fun label(): String = "notas"
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val files = result.generatedFilesByName()
        assertFalse(files.keys.any { it.endsWith("RepositoryQueued.kt") })
        val module = files.values.single { "factory<NotesRepository>" in it }
        assertContains(module, "factory<NotesRepository> { NotesRepositoryImpl() }")
        assertContains(module, "factory<LogRepository> { LogRepositoryImpl() }")
        assertContains(module, "factory<ParallelRepository> { ParallelRepositoryImpl() }")
        assertFalse("koreSyncModule" in module)
    }

    @Test
    fun givenQueueAnnotationsOutsideImplementation_thenRejectsThem() = assertDiagnostics(
        """
        @Concurrent class Other
        @Concurrent suspend fun top() {}
        interface OtherRepository {
            @SharedQueue(Marker::class) suspend fun work(@QueueKey id: Int)
        }
        object Marker
        """,
        "@Concurrent notes.Other va en una implementación @Repository",
        "@Concurrent notes.top va en una implementación @Repository",
        "@SharedQueue notes.OtherRepository.work va en una implementación @Repository",
        "@QueueKey notes.OtherRepository.work(id) va en una implementación @Repository",
    )

    @Test
    fun givenQueueAnnotationsOnHelperFunctions_thenRejectsThem() = assertDiagnostics(
        """
        interface NotesRepository
        object Marker
        @Repository class NotesRepositoryImpl(@QueueKey id: Int = 0) : NotesRepository {
            @Concurrent @SharedQueue(Marker::class) suspend fun helper(@QueueKey id: Int) {}
        }
        """,
        "@Concurrent notes.NotesRepositoryImpl.helper debe sobrescribir",
        "@SharedQueue notes.NotesRepositoryImpl.helper debe sobrescribir",
        "@QueueKey notes.NotesRepositoryImpl.helper debe sobrescribir",
        "@QueueKey notes.NotesRepositoryImpl.<init> debe sobrescribir",
    )

    @Test
    fun givenQueueAnnotationsOnDirectFunctions_thenRejectsThem() = assertDiagnostics(
        """
        object Marker
        interface NotesRepository {
            fun label(id: Int)
            suspend fun stream(): StateFlow<Int>
            suspend fun refresh(id: Int)
        }
        @Repository class NotesRepositoryImpl : NotesRepository {
            @Concurrent override fun label(@QueueKey id: Int) {}
            @SharedQueue(Marker::class) override suspend fun stream(): StateFlow<Int> = MutableStateFlow(0)
            @Concurrent override suspend fun refresh(@QueueKey id: Int) {}
        }
        interface LogRepository {
            suspend fun clear()
            suspend fun write()
        }
        @Concurrent @Repository class LogRepositoryImpl : LogRepository {
            @SharedQueue(Marker::class) override suspend fun clear() {}
            @Concurrent override suspend fun write() {}
        }
        """,
        "@Concurrent notes.NotesRepositoryImpl.label sobra",
        "@QueueKey notes.NotesRepositoryImpl.label requiere una función en cola",
        "@SharedQueue notes.NotesRepositoryImpl.stream requiere una función en cola",
        "@QueueKey notes.NotesRepositoryImpl.refresh requiere una función en cola",
        "@SharedQueue notes.LogRepositoryImpl.clear requiere una función en cola",
        "@Concurrent notes.LogRepositoryImpl.write sobra",
    )

    @Test
    fun givenQueueKeys_thenRequiresStructuralEqualityAndAcceptsNullableTypes() {
        val contracts = """
            data class Id(val value: String)
            data object All
            enum class Kind { Note }
            @JvmInline value class Revision(val value: Int)
            class Other
        """
        assertDiagnostics(
            """
            $contracts
            interface NotesRepository { suspend fun save(id: Other?) }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(@QueueKey id: Other?) {}
            }
        """,
            "@QueueKey notes.NotesRepositoryImpl.save(id) requiere un tipo con igualdad estructural",
        )
        val result =
            compile(
                source(
                    """
            $contracts
            interface NotesRepository { suspend fun save(id: Id?, all: All, kind: Kind, revision: Revision) }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(@QueueKey id: Id?, @QueueKey all: All, @QueueKey kind: Kind,
                    @QueueKey revision: Revision) {}
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenValueClassFromClasspath_thenAcceptsItAsQueueKey() {
        val library =
            compile(
                SourceFile.kotlin(
                    "Revision.kt",
                    """
            package lib
            @JvmInline value class Revision(val value: Int)
                    """.trimIndent(),
                ),
            )
        assertEquals(ExitCode.OK, library.exitCode, library.messages)

        val result =
            compile(
                source(
                    """
            import lib.Revision
            interface NotesRepository { suspend fun save(revision: Revision) }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(@QueueKey revision: Revision) {}
            }
        """,
                ),
                classpath = listOf(library.outputDirectory),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(result.generatedFilesByName().getValue("NotesRepositoryQueued.kt"), ", revision)")
    }

    @Test
    fun givenOptInTypesInSignature_thenWrapperOptsIn() {
        val contract = SourceFile.kotlin(
            "Contract.kt",
            """
            @file:OptIn(ParameterApi::class, ReturnApi::class, ArgumentApi::class, BoundApi::class)
            package notes

            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class ParameterApi
            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class ReturnApi
            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class ArgumentApi
            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class BoundApi

            @ParameterApi class Draft
            @ReturnApi class Summary
            @ArgumentApi class Note
            @BoundApi interface Identifier

            interface NotesRepository {
                suspend fun save(draft: Draft): Summary
                suspend fun list(): List<Note>
                suspend fun <T : Identifier> store(id: T)
            }
            """.trimIndent(),
        )
        val result =
            compile(
                contract,
                source(
                    """
            @OptIn(ParameterApi::class, ReturnApi::class, ArgumentApi::class, BoundApi::class)
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(draft: Draft): Summary = Summary()
                override suspend fun list(): List<Note> = emptyList()
                override suspend fun <T : Identifier> store(id: T) {}
            }
        """,
                ),
                options = moduleOptions,
            )

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val wrapper = result.generatedFilesByName().getValue("NotesRepositoryQueued.kt")
        for (marker in listOf("ParameterApi", "ReturnApi", "ArgumentApi", "BoundApi")) {
            assertContains(wrapper, "$marker::class")
        }
    }

    @Test
    fun givenOptInMember_thenWrapperOptsIn() {
        val result =
            compile(
                source(
                    """
            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class ExperimentalSync

            interface NotesRepository { @ExperimentalSync suspend fun sync() }

            @Repository class NotesRepositoryImpl : NotesRepository {
                @ExperimentalSync override suspend fun sync() {}
            }
        """,
                ),
                options = moduleOptions,
            )

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(result.generatedFilesByName().getValue("NotesRepositoryQueued.kt"), "ExperimentalSync::class")
    }

    @Test
    fun givenDeprecatedMembers_thenWrapperCompilesWithoutDeprecationWarnings() {
        val result =
            compile(
                source(
                    """
            interface NotesRepository {
                @Deprecated("Usa sync", level = DeprecationLevel.ERROR)
                suspend fun legacy()
                @Deprecated("Usa sync", level = DeprecationLevel.WARNING)
                suspend fun old()
            }

            @Repository class NotesRepositoryImpl : NotesRepository {
                @Deprecated("Usa sync", level = DeprecationLevel.ERROR)
                override suspend fun legacy() {}
                @Deprecated("Usa sync", level = DeprecationLevel.WARNING)
                override suspend fun old() {}
            }
        """,
                ),
                options = moduleOptions,
            ) {
                allWarningsAsErrors = true
            }

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenSharedQueueWithDifferentKeyShapes_thenRejectsEveryMismatch() {
        for (parameters in listOf("", "id: Int", "id: String, revision: Int")) {
            val keys = parameters.split(", ").filter { it.isNotEmpty() }.joinToString { "@QueueKey $it" }
            val result =
                compile(
                    source(
                        """
                object Mutations
                interface NotesRepository { suspend fun save(id: String) }
                @Repository class NotesRepositoryImpl : NotesRepository {
                    @SharedQueue(Mutations::class) override suspend fun save(@QueueKey id: String) {}
                }
                interface ArchiveRepository { suspend fun remove($parameters) }
                @Repository class ArchiveRepositoryImpl : ArchiveRepository {
                    @SharedQueue(Mutations::class) override suspend fun remove($keys) {}
                }
            """,
                    ),
                    options = moduleOptions,
                )
            assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
            assertContains(result.messages, "comparten cola solo si usan los mismos @QueueKey")
        }
    }

    @Test
    fun givenNestedRepository_whenProcessed_thenKeepsNameBoundaries() {
        val result =
            compile(
                source(
                    """
            interface NotesRepository { suspend fun sync() }
            object Admin {
                @Repository class NotesRepositoryImpl : NotesRepository {
                    override suspend fun sync() {}
                }
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(
            result.generatedFilesByName().getValue("Admin_NotesRepositoryQueued.kt"),
            "class Admin_NotesRepositoryQueued",
        )
    }

    @Test
    fun givenExistingWrapperName_thenReportsClassCollision() = assertDiagnostics(
        """
        interface NotesRepository { suspend fun sync() }
        @Repository class NotesRepositoryImpl : NotesRepository {
            override suspend fun sync() {}
        }
        class NotesRepositoryQueued
        """,
        "@Repository notes.NotesRepositoryImpl no puede generar notes.NotesRepositoryQueued: ya existe una clase con ese nombre",
    )

    @Test
    fun givenTwoWrappersWithSameName_thenReportsGeneratedClassCollision() {
        val result =
            compile(
                source(
                    """
            object Admin {
                interface NotesRepository { suspend fun sync() }
                @Repository class NotesRepositoryImpl : NotesRepository {
                    override suspend fun sync() {}
                }
            }
            interface Admin_NotesRepository { suspend fun sync() }
            @Repository class Admin_NotesRepositoryImpl : Admin_NotesRepository {
                override suspend fun sync() {}
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "no puede generar notes.Admin_NotesRepositoryQueued: es el envoltorio de")
    }

    @Test
    fun givenUnsupportedSignatures_thenRequiresConcurrent() = assertDiagnostics(
        """
        interface NotesRepository {
            suspend fun String.normalize(): String
            suspend fun <T> definitely(value: T & Any): T & Any
            context(label: String)
            suspend fun sync(): String
        }
        @Repository class NotesRepositoryImpl : NotesRepository {
            override suspend fun String.normalize(): String = this
            override suspend fun <T> definitely(value: T & Any): T & Any = value
            context(label: String)
            override suspend fun sync(): String = label
        }
        """,
        "@Repository notes.NotesRepositoryImpl.normalize tiene una firma que Kore no puede reproducir: marca la función con @Concurrent",
        "@Repository notes.NotesRepositoryImpl.sync tiene una firma que Kore no puede reproducir: marca la función con @Concurrent",
        "@Repository notes.NotesRepositoryImpl.definitely tiene una firma que Kore no puede reproducir: marca la función con @Concurrent",
    )

    @Test
    fun givenMissingKoreSync_thenReportsHowToEnableOrSkipQueues() {
        val result = compile(
            SourceFile.kotlin(
                "Notes.kt",
                """
                package notes
                import com.keltam.kore.Repository
                interface NotesRepository { suspend fun sync() }
                @Repository class NotesRepositoryImpl : NotesRepository {
                    override suspend fun sync() {}
                }
                """.trimIndent(),
            ),
            classpath = listOf(classpathOf(com.keltam.kore.Repository::class.java)),
            inheritClassPath = false,
            options = moduleOptions,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(
            result.messages,
            "[Kore] @Repository notes.NotesRepositoryImpl.sync necesita kore-sync: aplica el plugin de Kore " +
                "o agrega kore-sync al classpath. @Concurrent saca la función de la cola",
        )
    }

    @Test
    fun givenSharedQueue_whenKoinResolvesFactories_thenSerializesCallsAcrossModules() {
        val archive =
            compile(
                source(
                    """
            object Mutations
            interface ArchiveRepository { suspend fun delete(id: Int, block: suspend () -> Unit) }
            @Repository class ArchiveRepositoryImpl : ArchiveRepository {
                @SharedQueue(Mutations::class)
                override suspend fun delete(@QueueKey id: Int, block: suspend () -> Unit) = block()
            }
        """,
                ),
                options = mapOf("kore.moduleId" to ":archive"),
            )
        assertEquals(ExitCode.OK, archive.exitCode, archive.messages)

        val notes = compile(
            source(
                """
                import com.keltam.kore.generated.KoreModule__carchive
                import com.keltam.kore.generated.KoreModule__cnotes
                import kotlinx.coroutines.*
                import org.koin.dsl.koinApplication

                interface NotesRepository {
                    suspend fun sync(block: suspend () -> Unit)
                    suspend fun refresh(block: suspend () -> Unit)
                    suspend fun save(id: Int, block: suspend () -> Unit)
                    suspend fun stream(block: suspend () -> Unit): Flow<Int>
                    fun listOf(base: String, id: Int): String = error("La clave usa kotlin.collections.listOf")
                }

                @Repository class NotesRepositoryImpl : NotesRepository {
                    override suspend fun sync(block: suspend () -> Unit) = block()
                    @Concurrent override suspend fun refresh(block: suspend () -> Unit) = block()
                    @SharedQueue(Mutations::class)
                    override suspend fun save(@QueueKey id: Int, block: suspend () -> Unit) = block()
                    override suspend fun stream(block: suspend () -> Unit): Flow<Int> {
                        block()
                        return flowOf(1)
                    }
                }

                private typealias Call = suspend (suspend () -> Unit) -> Unit

                object Check {
                    fun run(): String = runBlocking {
                        val application = koinApplication {
                            // Los dos módulos incluyen koreSyncModule. Cargarlo dos veces sería un override.
                            allowOverride(false)
                            modules(KoreModule__carchive.module, KoreModule__cnotes.module)
                        }
                        try {
                            val first = application.koin.get<NotesRepository>()
                            val second = application.koin.get<NotesRepository>()
                            val archive = application.koin.get<ArchiveRepository>()
                            check(first !== second)
                            checkOverlap(false, first::sync, second::sync)
                            checkOverlap(true, first::refresh, second::refresh)
                            checkOverlap(true, { first.stream(it) }, { second.stream(it) })
                            checkOverlap(true, { first.save(1, it) }, { second.save(2, it) })
                            checkOverlap(false, { first.save(1, it) }, { archive.delete(1, it) })
                            "colas compartidas"
                        } finally {
                            application.close()
                        }
                    }

                    private suspend fun checkOverlap(expected: Boolean, first: Call, second: Call) = withTimeout(5_000) {
                        val release = CompletableDeferred<Unit>()
                        val entered = CompletableDeferred<Unit>()
                        val a = launch(start = CoroutineStart.UNDISPATCHED) { first { release.await() } }
                        val b = launch(start = CoroutineStart.UNDISPATCHED) { second { entered.complete(Unit) } }
                        check(entered.isCompleted == expected)
                        release.complete(Unit)
                        a.join()
                        b.join()
                        check(entered.isCompleted)
                    }
                }
            """,
            ),
            classpath = listOf(archive.outputDirectory),
            options = moduleOptions,
        )
        assertEquals(ExitCode.OK, notes.exitCode, notes.messages)
        assertEquals("colas compartidas", notes.run("notes.Check"))
    }

    private fun assertDiagnostics(
        code: String,
        vararg diagnostics: String,
    ) {
        val result = compile(
            source(code),
            options = moduleOptions,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        diagnostics.forEach { assertContains(result.messages, "[Kore] $it") }
    }

    private fun source(code: String) = SourceFile.kotlin(
        "Notes.kt",
        """
        package notes
        import com.keltam.kore.Repository
        import com.keltam.kore.sync.*
        import kotlinx.coroutines.flow.*
        """.trimIndent() + "\n" + code.trimIndent(),
    )

    private fun classpathOf(type: Class<*>) = java.io.File(
        type.protectionDomain.codeSource.location
            .toURI(),
    )

    private val moduleOptions = mapOf("kore.moduleId" to ":notes")
}
