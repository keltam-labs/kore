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
                    code = """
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
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertEquals(
            expected = "2, 7/true/ok",
            actual = result.run(className = "notes.Check"),
        )
    }

    @Test
    fun givenQueuedRepository_whenProcessed_thenGeneratesSignaturesKeysAndRegistration() {
        val result =
            compile(
                source(
                    code = """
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
                override suspend fun genericStream(): NotesFlow<Int> = error("No stream")
                override suspend fun <T : Stream<Int>> boundedStream(): T = error("No stream")
                override fun label(): String = "notes"
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val files = result.generatedFilesByName()
        val wrapper = files.getValue(key = "NotesRepositoryQueued.kt")
        assertContains(
            charSequence = wrapper,
            other = "NotesRepository by impl",
        )
        assertContains(
            charSequence = wrapper,
            other = "notes.NotesRepository#sync()",
        )
        assertContains(
            charSequence = wrapper,
            other = "notes.NotesRepository#save(kotlin.String)",
        )
        assertContains(
            charSequence = wrapper,
            other = "notes.NotesRepository#save(kotlin.String,kotlin.Int?)",
        )
        assertContains(
            charSequence = wrapper,
            other = "notes.NotesRepository#inherited(kotlin.String?)",
        )
        assertContains(
            charSequence = wrapper,
            other = "shared:notes.Mutations",
        )
        assertContains(
            charSequence = wrapper,
            other = ", id, revision)",
        )
        assertContains(
            charSequence = wrapper,
            other = ", id)",
        )
        assertContains(
            charSequence = wrapper,
            other = "vararg numbers: Int",
        )
        assertContains(
            charSequence = wrapper,
            other = "aggregate(*numbers)",
        )
        assertContains(
            charSequence = wrapper,
            other = "vararg values: Array<String>",
        )
        assertContains(
            charSequence = wrapper,
            other = "#convert(T)<T:kotlin.Number>",
        )
        assertContains(
            charSequence = wrapper,
            other = "#convert(T)<T:kotlin.CharSequence>",
        )
        assertContains(
            charSequence = wrapper,
            other = "echo<T>(`value`)",
        )
        for (direct in listOf("parallel", "stream", "genericStream", "boundedStream", "label")) {
            assertFalse(actual = "fun $direct(" in wrapper)
        }
        val module = files.values.single { "factory<NotesRepository>" in it }
        assertContains(
            charSequence = module,
            other = "NotesRepositoryQueued(NotesRepositoryImpl(), get())",
        )
        assertContains(
            charSequence = module.substringAfter(delimiter = "includes(").substringBefore(delimiter = ")"),
            other = "koreSyncModule",
        )
    }

    @Test
    fun givenDirectFunctionsOnly_thenRegistersImplementationWithoutWrapper() {
        val result =
            compile(
                source(
                    code = """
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
                override fun label(): String = "notes"
            }
        """,
                ),
                options = moduleOptions,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val files = result.generatedFilesByName()
        assertFalse(actual = files.keys.any { it.endsWith(suffix = "RepositoryQueued.kt") })
        val module = files.values.single { "factory<NotesRepository>" in it }
        assertContains(
            charSequence = module,
            other = "factory<NotesRepository> { NotesRepositoryImpl() }",
        )
        assertContains(
            charSequence = module,
            other = "factory<LogRepository> { LogRepositoryImpl() }",
        )
        assertContains(
            charSequence = module,
            other = "factory<ParallelRepository> { ParallelRepositoryImpl() }",
        )
        assertFalse(actual = "koreSyncModule" in module)
    }

    @Test
    fun givenQueueAnnotationsOutsideImplementation_thenRejectsThem() = assertDiagnostics(
        code = """
        @Concurrent class Other
        @Concurrent suspend fun top() {}
        interface OtherRepository {
            @SharedQueue(Marker::class) suspend fun work(@QueueKey id: Int)
        }
        object Marker
        """,
        "@Concurrent notes.Other belongs on a @Repository implementation",
        "@Concurrent notes.top belongs on a @Repository implementation",
        "@SharedQueue notes.OtherRepository.work belongs on a @Repository implementation",
        "@QueueKey notes.OtherRepository.work(id) belongs on a @Repository implementation",
    )

    @Test
    fun givenQueueAnnotationsOnHelperFunctions_thenRejectsThem() = assertDiagnostics(
        code = """
        interface NotesRepository
        object Marker
        @Repository class NotesRepositoryImpl(@QueueKey id: Int = 0) : NotesRepository {
            @Concurrent @SharedQueue(Marker::class) suspend fun helper(@QueueKey id: Int) {}
        }
        """,
        "@Concurrent notes.NotesRepositoryImpl.helper must override",
        "@SharedQueue notes.NotesRepositoryImpl.helper must override",
        "@QueueKey notes.NotesRepositoryImpl.helper must override",
        "@QueueKey notes.NotesRepositoryImpl.<init> must override",
    )

    @Test
    fun givenQueueAnnotationsOnDirectFunctions_thenRejectsThem() = assertDiagnostics(
        code = """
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
        "@Concurrent notes.NotesRepositoryImpl.label is redundant",
        "@QueueKey notes.NotesRepositoryImpl.label requires a queued function",
        "@SharedQueue notes.NotesRepositoryImpl.stream requires a queued function",
        "@QueueKey notes.NotesRepositoryImpl.refresh requires a queued function",
        "@SharedQueue notes.LogRepositoryImpl.clear requires a queued function",
        "@Concurrent notes.LogRepositoryImpl.write is redundant",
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
            code = """
            $contracts
            interface NotesRepository { suspend fun save(id: Other?) }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(@QueueKey id: Other?) {}
            }
        """,
            "@QueueKey notes.NotesRepositoryImpl.save(id) requires a type with structural equality",
        )
        val result =
            compile(
                source(
                    code = """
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
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
    }

    @Test
    fun givenValueClassFromClasspath_thenAcceptsItAsQueueKey() {
        val library =
            compile(
                SourceFile.kotlin(
                    name = "Revision.kt",
                    contents = """
            package lib
            @JvmInline value class Revision(val value: Int)
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = library.exitCode,
            message = library.messages,
        )

        val result =
            compile(
                source(
                    code = """
            import lib.Revision
            interface NotesRepository { suspend fun save(revision: Revision) }
            @Repository class NotesRepositoryImpl : NotesRepository {
                override suspend fun save(@QueueKey revision: Revision) {}
            }
        """,
                ),
                classpath = listOf(element = library.outputDirectory),
                options = moduleOptions,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(key = "NotesRepositoryQueued.kt"),
            other = ", revision)",
        )
    }

    @Test
    fun givenOptInTypesInSignature_thenWrapperOptsIn() {
        val contract = SourceFile.kotlin(
            name = "Contract.kt",
            contents = """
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
                    code = """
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

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val wrapper = result.generatedFilesByName().getValue(key = "NotesRepositoryQueued.kt")
        for (marker in listOf("ParameterApi", "ReturnApi", "ArgumentApi", "BoundApi")) {
            assertContains(
                charSequence = wrapper,
                other = "$marker::class",
            )
        }
    }

    @Test
    fun givenOptInMember_thenWrapperOptsIn() {
        val result =
            compile(
                source(
                    code = """
            @RequiresOptIn(level = RequiresOptIn.Level.ERROR) annotation class ExperimentalSync

            interface NotesRepository { @ExperimentalSync suspend fun sync() }

            @Repository class NotesRepositoryImpl : NotesRepository {
                @ExperimentalSync override suspend fun sync() {}
            }
        """,
                ),
                options = moduleOptions,
            )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(key = "NotesRepositoryQueued.kt"),
            other = "ExperimentalSync::class",
        )
    }

    @Test
    fun givenDeprecatedMembers_thenWrapperCompilesWithoutDeprecationWarnings() {
        val result =
            compile(
                source(
                    code = """
            interface NotesRepository {
                @Deprecated("Use sync", level = DeprecationLevel.ERROR)
                suspend fun legacy()
                @Deprecated("Use sync", level = DeprecationLevel.WARNING)
                suspend fun old()
            }

            @Repository class NotesRepositoryImpl : NotesRepository {
                @Deprecated("Use sync", level = DeprecationLevel.ERROR)
                override suspend fun legacy() {}
                @Deprecated("Use sync", level = DeprecationLevel.WARNING)
                override suspend fun old() {}
            }
        """,
                ),
                options = moduleOptions,
            ) {
                allWarningsAsErrors = true
            }

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
    }

    @Test
    fun givenSharedQueueWithDifferentKeyShapes_thenRejectsEveryMismatch() {
        for (parameters in listOf("", "id: Int", "id: String, revision: Int")) {
            val keys = parameters.split(", ").filter { it.isNotEmpty() }.joinToString { "@QueueKey $it" }
            val result =
                compile(
                    source(
                        code = """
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
            assertEquals(
                expected = ExitCode.COMPILATION_ERROR,
                actual = result.exitCode,
                message = result.messages,
            )
            assertContains(
                charSequence = result.messages,
                other = "share a queue only if they use the same @QueueKey",
            )
        }
    }

    @Test
    fun givenNestedRepository_whenProcessed_thenKeepsNameBoundaries() {
        val result =
            compile(
                source(
                    code = """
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
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(key = "Admin_NotesRepositoryQueued.kt"),
            other = "class Admin_NotesRepositoryQueued",
        )
    }

    @Test
    fun givenExistingWrapperName_thenReportsClassCollision() = assertDiagnostics(
        code = """
        interface NotesRepository { suspend fun sync() }
        @Repository class NotesRepositoryImpl : NotesRepository {
            override suspend fun sync() {}
        }
        class NotesRepositoryQueued
        """,
        "@Repository notes.NotesRepositoryImpl cannot generate notes.NotesRepositoryQueued: " +
            "a class with that name already exists",
    )

    @Test
    fun givenTwoWrappersWithSameName_thenReportsGeneratedClassCollision() {
        val result =
            compile(
                source(
                    code = """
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
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "cannot generate notes.Admin_NotesRepositoryQueued: it wraps",
        )
    }

    @Test
    fun givenUnsupportedSignatures_thenRequiresConcurrent() = assertDiagnostics(
        code = """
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
        "@Repository notes.NotesRepositoryImpl.normalize has a signature Kore cannot reproduce: " +
            "mark the function with @Concurrent",
        "@Repository notes.NotesRepositoryImpl.sync has a signature Kore cannot reproduce: " +
            "mark the function with @Concurrent",
        "@Repository notes.NotesRepositoryImpl.definitely has a signature Kore cannot reproduce: " +
            "mark the function with @Concurrent",
    )

    @Test
    fun givenMissingKoreSync_thenReportsHowToEnableOrSkipQueues() {
        val result = compile(
            SourceFile.kotlin(
                name = "Notes.kt",
                contents = """
                package notes
                import com.keltam.kore.Repository
                interface NotesRepository { suspend fun sync() }
                @Repository class NotesRepositoryImpl : NotesRepository {
                    override suspend fun sync() {}
                }
                """.trimIndent(),
            ),
            classpath = listOf(element = classpathOf(type = com.keltam.kore.Repository::class.java)),
            inheritClassPath = false,
            options = moduleOptions,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @Repository notes.NotesRepositoryImpl.sync needs kore-sync. Apply the Kore plugin " +
                "or add kore-sync to the classpath. @Concurrent bypasses the queue",
        )
    }

    @Test
    fun givenSharedQueue_whenKoinResolvesFactories_thenSerializesCallsAcrossModules() {
        val archive =
            compile(
                source(
                    code = """
            object Mutations
            interface ArchiveRepository { suspend fun delete(id: Int, block: suspend () -> Unit) }
            @Repository class ArchiveRepositoryImpl : ArchiveRepository {
                @SharedQueue(Mutations::class)
                override suspend fun delete(@QueueKey id: Int, block: suspend () -> Unit) = block()
            }
        """,
                ),
                options = mapOf(pair = "kore.moduleId" to ":archive"),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = archive.exitCode,
            message = archive.messages,
        )

        val notes = compile(
            source(
                code = """
                import com.keltam.kore.generated.KoreModule__carchive
                import com.keltam.kore.generated.KoreModule__cnotes
                import kotlinx.coroutines.*
                import org.koin.dsl.koinApplication

                interface NotesRepository {
                    suspend fun sync(block: suspend () -> Unit)
                    suspend fun refresh(block: suspend () -> Unit)
                    suspend fun save(id: Int, block: suspend () -> Unit)
                    suspend fun stream(block: suspend () -> Unit): Flow<Int>
                    fun listOf(base: String, id: Int): String = error("The key uses kotlin.collections.listOf")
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
                            // Both modules include koreSyncModule. Loading it twice would cause an override.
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
                            "shared queues"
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
            classpath = listOf(element = archive.outputDirectory),
            options = moduleOptions,
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = notes.exitCode,
            message = notes.messages,
        )
        assertEquals(
            expected = "shared queues",
            actual = notes.run(className = "notes.Check"),
        )
    }

    private fun assertDiagnostics(
        code: String,
        vararg diagnostics: String,
    ) {
        val result = compile(
            source(code = code),
            options = moduleOptions,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        diagnostics.forEach {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] $it",
            )
        }
    }

    private fun source(code: String) = SourceFile.kotlin(
        name = "Notes.kt",
        contents = """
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

    private val moduleOptions = mapOf(pair = "kore.moduleId" to ":notes")
}
