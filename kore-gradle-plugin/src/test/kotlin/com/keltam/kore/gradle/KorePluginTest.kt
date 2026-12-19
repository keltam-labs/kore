package com.keltam.kore.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KorePluginTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val kotlinVersion = System.getProperty("kotlinVersion")
    private val kspVersion = System.getProperty("kspVersion")
    private val koreVersion = System.getProperty("koreVersion")
    private val agpVersion = System.getProperty("agpVersion")
    private val composeVersion = System.getProperty("composeVersion")

    @Test
    fun `JVM infiere application y aplica KSP desde el classpath`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion" apply false
                id("com.keltam.kore") version "$koreVersion"
                id("application")
            }
            group = "com.ejemplo.demo"
            kore {
                exclude(":feature:notes", ":feature:about")
                compose()
                testing()
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        val runtime = listOf(coordinate("kore"), coordinate("kore-compose"), coordinate("kore-output"), coordinate("kore-sync")).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        assertContains(result.output, "processors=${coordinate("kore-compiler")}")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.start=false")
        assertContains(result.output, "kore.package=com.ejemplo.demo")
        assertContains(result.output, "kore.exclude=:feature:notes,:feature:about")
    }

    @Test
    fun `JVM sin app omite el argumento kore app`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.moduleId=:consumer")
        assertFalse("kore.design=true" in result.output)
        assertContains(result.output, "runtime=${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertFalse(result.output.lineSequence().any { it.startsWith("kore.app=") || it.startsWith("kore.start=") })
        val tasks = runner(fixture, ":consumer:tasks", "--all").build()
        assertFalse("generateKoreStart" in tasks.output)
        assertFalse("koreCheckModules" in tasks.output)
    }

    @Test
    fun `KMP configura commonMain y usa Maven aunque exista un proyecto kore`() {
        val fixture = fixture(
            """
            plugins {
                id("com.keltam.kore") version "$koreVersion"
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
            }
            group = "com.ejemplo.otro"
            kotlin { jvm() }
            // Fuerza una tarea KSP del target, sin resolver su classpath.
            dependencies { add("kspJvm", "${coordinate("kore-compiler")}") }
            kore {
                app()
                packageName.set("com.ejemplo.kmp")
                networking()
                testing()
            }
            ${diagnostics("commonMainImplementation", "kspCommonMainMetadata", "commonTestImplementation")}
            tasks.named("diagnose") {
                doLast {
                    val generated = layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin").get().asFile
                    check(generated in kotlin.sourceSets.getByName("commonMain").kotlin.srcDirs)
                }
            }
            """,
            withKoreProject = true,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        val runtime = listOf(coordinate("kore"), coordinate("kore-networking"), coordinate("kore-output"), coordinate("kore-sync")).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        assertContains(result.output, "processors=${coordinate("kore-compiler")}")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.package=com.ejemplo.kmp")
    }

    @Test
    fun `la identidad MCP coincide con los vectores de la CLI`() {
        assertEquals("e71b271ed7e4189e400b15e5ea20ef46", mcpProjectId("com.ejemplo.config", "Notas"))
        assertEquals("adc0ad60dd43ed84d84ae8e1ea140565", mcpProjectId("com.ejemplo.config", ""))
    }

    @Test
    fun `Android agrega el puente y el token solo a variantes depurables`() {
        val fixture = androidFixture(
            """
            plugins {
                id("com.android.application") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            android {
                ${androidSdkConfig("com.ejemplo.android", app = true)}
            }
            kore {
                packageName.set("com.ejemplo.distinto")
                androidHost("com.ejemplo.shared")
            }
            repositories {
                google()
                mavenCentral()
            }
            tasks.register("mcpClasspaths") {
                doLast {
                    for (variant in listOf("debug", "release")) {
                        for (kind in listOf("Compile", "Runtime")) {
                            val configuration = configurations.getByName("${'$'}variant${'$'}{kind}Classpath")
                            val modules = configuration.incoming.resolutionResult.allComponents.mapNotNull {
                                it.moduleVersion?.name
                            }.toSet()
                            println("${'$'}variant${'$'}kind=${'$'}{modules.filter { it in setOf("kore-driver", "kore-mcp") }.sorted()}")
                        }
                    }
                }
            }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("gradle.properties").appendText("android.useAndroidX=true\n")
        fixture.resolve("kore.json").writeText("""{"basePackage":"com.ejemplo.config","name":"Notas","mcp":{"port":40731}}""")
        val home = fixture.resolve("test-home").apply { mkdir() }
        val token = "ab".repeat(32)
        val tokenDir = home.resolve(".kore/mcp")
        val tokenFile = tokenDir.resolve("token")
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            Files.createDirectories(tokenDir.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            Files.createFile(tokenFile.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } else {
            tokenDir.mkdirs()
        }
        tokenFile.writeText(token)
        val homeProperty = "-Duser.home=${home.absolutePath}"
        val disabled = runner(fixture, ":consumer:mcpClasspaths", ":consumer:generateKoreStart", homeProperty).build()
        for (variant in listOf("debug", "release")) {
            for (kind in listOf("Compile", "Runtime")) assertContains(disabled.output, "$variant$kind=[]")
        }
        assertFalse(fixture.resolve("consumer/build/generated/kore/mcp").exists())

        fixture.resolve("local.properties").appendText("kore.mcp=true\n")
        val enabled = runner(
            fixture, ":consumer:mcpClasspaths", ":consumer:generateDebugSources",
            ":consumer:generateKoreStart", homeProperty,
        ).build()
        for (kind in listOf("Compile", "Runtime")) {
            assertContains(enabled.output, "debug$kind=[kore-driver, kore-mcp]")
            assertContains(enabled.output, "release$kind=[]")
        }
        assertEquals(TaskOutcome.SUCCESS, enabled.task(":consumer:generateDebugKoreMcp")?.outcome)
        assertContains(listOf(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE), enabled.task(":consumer:generateKoreStart")?.outcome)
        val release = runner(fixture, "assembleRelease", homeProperty).buildAndFail()
        assertContains(release.output, "desactiva kore.mcp para empaquetar (assembleRelease)")
        val generated = fixture.resolve("consumer/build/generated/kore")
        val debug = generated.resolve("mcp/Debug/KoreMcpStart.kt").readText()
        val debugStart = generated.resolve("start/debug/kotlin/com/ejemplo/android/KoreStart.kt").readText()
        assertContains(debug, "package `com`.`ejemplo`.`android`")
        assertContains(debugStart, "package `com`.`ejemplo`.`android`")
        assertContains(debug, "@OptIn(com.keltam.kore.KoreInternalApi::class)")
        assertContains(debugStart, "startKoreBridge(")
        val releaseStart = generated.resolve("start/kotlin/com/ejemplo/android/KoreStart.kt").readText()
        assertContains(releaseStart, "package `com`.`ejemplo`.`android`")
        assertContains(debugStart, "`com`.`ejemplo`.`shared`.startKore(config)")
        val projectId = "e71b271ed7e4189e400b15e5ea20ef46"
        val key = mcpProjectKey(token, projectId)
        assertContains(debug, """40731, "$projectId", "$key",""")
        assertFalse(token in debug)
        assertFalse(token in enabled.output)
        assertFalse(generated.resolve("start/kotlin").walkTopDown().filter(File::isFile).any {
            val source = it.readText()
            token in source || "startKoreBridge(" in source
        })
        val overridden = runner(fixture, ":consumer:mcpClasspaths", "-Pkore.mcp=false", homeProperty).build()
        assertContains(overridden.output, "debugCompile=[]")
        assertContains(overridden.output, "releaseRuntime=[]")
    }

    @Test
    fun `MCP bloquea distribuciones de Desktop y Web y permite tareas de desarrollo`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            kotlin {
                jvm("desktop")
                js { browser(); binaries.executable() }
                wasmJs { browser(); binaries.executable() }
            }
            kore { app(); packageName.set("com.ejemplo.mcp") }
            // Nombres de las tareas que instala Compose Desktop.
            tasks.register("packageDmg")
            tasks.register("createDistributable")
            tasks.register("proguardReleaseJars")
            tasks.register("distZip")
            tasks.named("build") { dependsOn("jsBrowserDistribution") }
            tasks.register("desarrollo") { doLast { println("desarrollo") } }
            """,
            withKoreBuild = true,
        )
        val home = fixture.resolve("test-home").apply { mkdir() }
        val homeProperty = "-Duser.home=${home.absolutePath}"
        for (name in listOf(
            "packageDmg", "createDistributable", "proguardReleaseJars",
            "jsBrowserProductionWebpack", "jsBrowserDistribution", "wasmJsBrowserDistribution", "distZip",
        )) {
            val task = if (name == "distZip") "consumer:$name" else ":consumer:$name"
            val result = runner(fixture, task, "-Pkore.mcp=true", homeProperty, "--dry-run").buildAndFail()
            assertContains(result.output, "desactiva kore.mcp para empaquetar ($name)")
        }
        val build = runner(
            fixture, ":consumer:build", "-Pkore.mcp=true", "-Pkore.ios=false", homeProperty, "--dry-run",
        ).build()
        assertContains(build.output, ":consumer:jsBrowserDistribution SKIPPED")
        val dev = runner(fixture, ":consumer:desarrollo", "-Pkore.mcp=true", homeProperty).build()
        assertEquals(TaskOutcome.SUCCESS, dev.task(":consumer:desarrollo")?.outcome)
        val disabled = runner(fixture, ":consumer:packageDmg", "-Pkore.mcp=false", "--dry-run").build()
        assertContains(disabled.output, ":consumer:packageDmg SKIPPED")
    }

    @Test
    fun `MCP omite las distribuciones indirectas de build assemble y releaseAll`() {
        val fixture = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            kotlin {
                jvm("desktop")
                js { browser(); binaries.executable() }
            }
            kore { app(); packageName.set("com.ejemplo.web") }
            tasks.register("packageDmg") {
                doLast { error("packageDmg no debe ejecutar sus acciones") }
            }
            tasks.named("jsBrowserDistribution") {
                doFirst { error("jsBrowserDistribution no debe ejecutar sus acciones") }
            }
            tasks.named("build") { dependsOn("jsBrowserDistribution") }
            tasks.named("assemble") {
                dependsOn("jsBrowserDistribution")
                doLast { println("assemble completado") }
            }
            tasks.register("releaseAll") {
                dependsOn("jsBrowserDistribution", "packageDmg")
                doLast { println("releaseAll completado") }
            }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("consumer/src/commonMain/kotlin/Main.kt").apply {
            parentFile.mkdirs()
            writeText("fun main() = Unit")
        }
        val home = fixture.resolve("test-home").apply { mkdir() }
        val result = runner(
            fixture, ":consumer:build", ":consumer:assemble", ":consumer:releaseAll",
            "-Pkore.mcp=true", "-Pkore.ios=false", "-Duser.home=${home.absolutePath}",
        ).build()
        for (name in listOf("jsBrowserDistribution", "packageDmg")) {
            assertEquals(TaskOutcome.SKIPPED, result.task(":consumer:$name")?.outcome)
            assertContains(result.output, "Kore (:consumer:$name): se omite la distribución con kore.mcp activo.")
        }
        for (name in listOf("build", "assemble", "releaseAll")) {
            assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:$name")?.outcome)
        }
    }

    @Test
    fun `el launcher encuentra el target JVM del modulo compartido hermano`() {
        val fixture = androidFixture(
            """
            plugins {
                id("com.android.application")
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            android {
                ${androidSdkConfig("com.ejemplo.launcher", app = true)}
            }
            kore { androidHost("com.ejemplo.shared") }
            dependencies { implementation(project(":shared")) }
            """,
            withKoreBuild = true,
        )
        // Como en kore init, el launcher y el módulo compartido ven las mismas clases de Kotlin.
        fixture.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion" apply false
                id("com.android.application") version "$agpVersion" apply false
            }
            """.trimIndent(),
        )
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":shared\")\n")
        fixture.moduleScript(":shared").apply {
            parentFile.mkdirs()
            writeText(
                """
                plugins { id("org.jetbrains.kotlin.multiplatform") }
                repositories {
                    google()
                    mavenCentral()
                }
                group = "com.ejemplo.shared"
                kotlin { jvm("desktop") }
                """.trimIndent(),
            )
        }
        val home = fixture.resolve("test-home").apply { mkdir() }
        val args = arrayOf("-Pkore.mcp=true", "-Duser.home=${home.absolutePath}")
        val result = runner(fixture, ":consumer:generateDebugKoreMcp", *args).build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateDebugKoreMcp")?.outcome)
        val bridge = fixture.resolve("consumer/build/generated/kore/mcp/Debug/KoreMcpStart.kt").readText()
        assertContains(bridge, "\", true)")
        val release = runner(fixture, ":consumer:assembleRelease", *args).buildAndFail()
        assertContains(release.output, "desactiva kore.mcp para empaquetar (assembleRelease)")
    }

    @Test
    fun `koreSpec informa cuando la app carece de target JVM`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { js { browser() } }
            kore { app(); packageName.set("com.ejemplo.web") }
            """,
        )
        val result = runner(fixture, ":consumer:koreSpec", "-q").build()
        assertContains(result.output, "kore-spec: sin-jvm")
    }

    @Test
    fun `la importacion KMP genera el arranque en el paquete configurado sin compilar`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { jvm() }
            kore {
                app()
                packageName.set("com.ejemplo.sync")
            }
            """,
        )

        val home = fixture.resolve("test-home").apply { mkdir() }
        val result = runner(fixture, ":consumer:prepareKotlinIdeaImport", "-Pkore.mcp=true", "-Duser.home=${home.absolutePath}").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateJvmKoreMcp")?.outcome)
        assertTrue(result.tasks.none { it.path.substringAfterLast(':').startsWith("compile") })
        val generated = fixture.resolve("consumer/build/generated/kore/start/kotlin/com/ejemplo/sync/KoreStart.kt").readText()
        assertContains(generated, "package `com`.`ejemplo`.`sync`")
        assertContains(generated, "fun startKore(config: KoinAppDeclaration): KoinApplication")
        assertContains(generated, "fun startKore(): KoinApplication")
        assertTrue(generated.indexOf("config()") < generated.indexOf("modules(koreModules)"))
    }

    @Test
    fun `la sincronizacion de una app Android genera el arranque sin compilar`() {
        val fixture = androidFixture(
            """
            plugins {
                id("com.android.application") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            android {
                ${androidSdkConfig("com.ejemplo.android", app = true)}
            }
            repositories {
                google()
                mavenCentral()
            }
            """,
            withKoreBuild = true,
        )
        val result = runner(fixture, ":consumer:generateDebugSources", "--configuration-cache").build()
        assertSyncStart(fixture, result, "com.ejemplo.android")
    }

    @Test
    fun `la importacion KMP con Android genera el arranque sin compilar`() {
        val fixture = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.android.kotlin.multiplatform.library") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin {
                android {
                    ${androidSdkConfig("com.ejemplo.kmp.android")}
                }
            }
            kore { app() }
            """,
        )
        val result = runner(fixture, ":consumer:prepareKotlinIdeaImport").build()
        assertSyncStart(fixture, result, "com.ejemplo.kmp.android")
    }

    @Test
    fun `KSP resuelve dependencias de commonMain con Android y Desktop sin iOS ni Web`() {
        val domain = ":features:notes:domain"
        val data = ":features:notes:data"
        val fixture = androidFixture("", withKoreBuild = true)
        fixture.resolve("gradle.properties").appendText("android.useAndroidX=true\n")
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\"$domain\", \"$data\")\n")

        for ((path, layer) in listOf(domain to "domain", data to "data")) {
            val script = fixture.moduleScript(path)
            script.parentFile.mkdirs()
            script.writeText(
                """
                plugins {
                    id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                    id("com.android.kotlin.multiplatform.library") version "$agpVersion"
                    id("com.google.devtools.ksp") version "$kspVersion"
                    id("com.keltam.kore") version "$koreVersion"
                }
                repositories {
                    google()
                    mavenCentral()
                }
                kotlin {
                    jvmToolchain(17)
                    android {
                        ${androidSdkConfig("com.ejemplo.notes.$layer")}
                    }
                    jvm("desktop")
                }
                """.trimIndent(),
            )
        }
        fixture.moduleScript(data).appendText(
            "\nkotlin.sourceSets.getByName(\"commonMain\").dependencies { implementation(project(\"$domain\")) }\n",
        )
        val domainSources = fixture.moduleScript(domain).parentFile.resolve("src/commonMain/kotlin")
        domainSources.mkdirs()
        domainSources.resolve("NotesRepository.kt").writeText(
            """
            package com.ejemplo.notes.domain

            interface NotesRepository {
                suspend fun sync(): String
            }
            """.trimIndent(),
        )
        val dataSources = fixture.moduleScript(data).parentFile.resolve("src/commonMain/kotlin")
        dataSources.mkdirs()
        dataSources.resolve("NotesRepositoryImpl.kt").writeText(
            """
            package com.ejemplo.notes.data

            import com.ejemplo.notes.domain.NotesRepository
            import com.keltam.kore.KoreModule
            import com.keltam.kore.Repository

            @Repository
            class NotesRepositoryImpl : NotesRepository {
                override suspend fun sync(): String = "desde data"
            }

            @KoreModule
            class NotesBindings

            fun notesModule() = NotesBindings().koinModule
            """.trimIndent(),
        )

        val result = runner(
            fixture,
            "$data:assemble",
            "-Pkore.ios=false",
            "-Pandroid.kmp.use.jvm.platform.type=false",
            "--no-configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, result.task("$data:kspCommonMainKotlinMetadata")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$data:compileKotlinDesktop")?.outcome)
        assertTrue(result.tasks.any {
            it.path.startsWith("$data:compile") && "Android" in it.path && it.outcome == TaskOutcome.SUCCESS
        })
    }

    private fun assertSyncStart(fixture: File, result: BuildResult, packageName: String) {
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        // Solo cuentan las tareas de la app: las del build de Kore incluido se compilan para poder usarlo. KSP sí
        // puede correr en el sync de Android, porque AGP prepara sus fuentes generadas; startKore no depende de él.
        val unexpectedTasks = result.tasks.map { it.path }.filter { path ->
            val name = path.substringAfterLast(':')
            path.startsWith(":consumer:") && name.startsWith("compile") && "Kotlin" in name
        }
        assertTrue(unexpectedTasks.isEmpty(), "Tareas de compilación durante el sync: $unexpectedTasks")
        val segments = packageName.split('.')
        val generated = fixture.resolve("consumer/build/generated/kore/start/kotlin")
            .resolve(segments.joinToString("/")).resolve("KoreStart.kt")
        assertTrue(generated.isFile, "No se generó $generated")
        assertContains(generated.readText(), "package ${segments.joinToString(".") { "`$it`" }}")
    }

    private fun androidSdkConfig(namespace: String, app: Boolean = false): String = """
        namespace = "$namespace"
        compileSdk {
            version = release(${System.getProperty("androidCompileSdk")}) {
                minorApiLevel = ${System.getProperty("androidCompileSdkMinor")}
            }
        }
        ${if (app) "defaultConfig { minSdk = " else "minSdk = ("}${System.getProperty("androidMinSdk")}${if (app) " }" else ")"}
    """.trimIndent()

    private fun androidFixture(script: String, withKoreBuild: Boolean = false): File {
        val koreBuild = File(System.getProperty("koreBuild"))
        val localProperties = Properties()
        val localFile = koreBuild.resolve("local.properties")
        if (localFile.isFile) localFile.inputStream().use { localProperties.load(it) }
        val sdk = sequenceOf(
            System.getenv("ANDROID_HOME"),
            System.getenv("ANDROID_SDK_ROOT"),
            localProperties.getProperty("sdk.dir"),
        ).filterNotNull().filter { it.isNotBlank() }
            .map { koreBuild.resolve(it) }.firstOrNull { it.isDirectory }
        assumeNotNull(sdk)

        return fixture(script, withKoreBuild = withKoreBuild).apply {
            val properties = Properties().apply { setProperty("sdk.dir", checkNotNull(sdk).absolutePath) }
            resolve("local.properties").outputStream().use { properties.store(it, null) }
        }
    }

    @Test
    fun `la generacion JVM reutiliza el configuration cache`() {
        val fixture = jvmAppFixture()
        val first = runner(fixture, ":consumer:prepareKotlinIdeaImport", "--configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, first.task(":consumer:generateKoreStart")?.outcome)

        val second = runner(fixture, ":consumer:prepareKotlinIdeaImport", "--configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":consumer:generateKoreStart")?.outcome)
        assertContains(second.output, "Reusing configuration cache.")
    }

    @Test
    fun `JVM compila y arranca con el plugin y el procesador del checkout`() {
        val fixture = jvmAppFixture(withKoreBuild = true)
        fixture.resolve("consumer/src/main/kotlin/Main.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.ejemplo.start

                import com.keltam.kore.Repository
                import kotlinx.coroutines.runBlocking
                import org.koin.core.context.stopKoin

                interface GreetingRepository {
                    suspend fun greeting(): String
                }

                @Repository
                class GreetingRepositoryImpl : GreetingRepository {
                    override suspend fun greeting(): String = "hola"
                }

                fun main() {
                    val repository = startKore().koin.get<GreetingRepository>()
                    check(repository is GreetingRepositoryQueued)
                    check(runBlocking { repository.greeting() } == "hola")
                    stopKoin()
                    val app = startKore { properties(mapOf("mode" to "configured")) }
                    check(app.koin.getProperty<String>("mode") == "configured")
                    stopKoin()
                    println("Kore arrancó")
                }
                """.trimIndent(),
            )
        }

        val result = runner(fixture, ":consumer:run").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:run")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        assertContains(result.output, "Kore arrancó")
        val modules = fixture.resolve("consumer/build/generated/ksp/main/kotlin/com/ejemplo/start/KoreModules.kt")
        assertContains(modules.readText(), "val koreModules")
        assertFalse("fun startKore" in modules.readText())
    }

    @Test
    fun `koreSpec compila el exportador y escribe el spec KSP sin arrancar la app`() {
        val fixture = jvmAppFixture(withKoreBuild = true)
        fixture.moduleScript(":consumer").appendText(
            "\nkotlin { explicitApi() }\n" +
                "layout.buildDirectory.set(layout.projectDirectory.dir(\"salida de prueba\"))\n",
        )
        fixture.writeJvmSource(
            ":consumer",
            "Main.kt",
            """
            package com.ejemplo.start

            public fun main(): Unit {
                error("koreSpec no ejecuta el main de la app")
            }
            """,
        )
        val result = runner(fixture, ":consumer:koreSpec", "-q", "--no-configuration-cache").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:compileKoreSpecMain")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:koreSpec")?.outcome)
        val specFile = fixture.resolve("consumer/salida de prueba/kore/kore-spec.json")
        val expectedLine = "kore-spec: ${specFile.canonicalPath}"
        assertContains(result.output.lineSequence().toList(), expectedLine)
        val spec = specFile.readText()
        assertContains(spec, "\"schemaVersion\":3")
        assertContains(spec, "\"id\":\":consumer\"")
        assertTrue(spec.trim().startsWith("{") && spec.trim().endsWith("}"))

        val repeated = runner(fixture, ":consumer:koreSpec", "-q", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, repeated.task(":consumer:exportKoreSpec")?.outcome)
        assertContains(repeated.output.lineSequence().toList(), expectedLine)
    }

    @Test
    fun `JVM compila domain con kore-annotations y arranca la app por capas`() {
        val fixture = fixture("", withKoreBuild = true)
        val domain = ":features:notes:domain"
        val data = ":features:notes:data"
        val ui = ":features:notes:ui"
        val app = ":apps:main"
        val modules = mapOf(
            domain to emptyList(),
            data to listOf(domain),
            ui to listOf(domain),
            app to listOf(data, ui),
        )
        fixture.resolve("settings.gradle.kts").appendText(modules.keys.joinToString("") { "\ninclude(\"$it\")" })
        modules.forEach { (module, dependencies) ->
            fixture.moduleScript(module).apply {
                parentFile.mkdirs()
                writeText(
                    """
                    plugins {
                        id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                        id("com.google.devtools.ksp") version "$kspVersion"
                        id("com.keltam.kore") version "$koreVersion"
                        ${if (module == app) """id("application")""" else ""}
                    }
                    repositories {
                        google()
                        mavenCentral()
                    }
                    group = "com.ejemplo.capas"
                    """.trimIndent() + "\n",
                )
                dependencies.forEach { appendText("dependencies { implementation(project(\"$it\")) }\n") }
            }
        }
        fixture.moduleScript(domain).appendText(
            """
            val resolvedCompileClasspath = configurations.named("compileClasspath")
            val checkDomainClasspath by tasks.registering {
                doLast {
                    val components = resolvedCompileClasspath.get().incoming.resolutionResult.allComponents
                    val projects = components.map { it.id }.filterIsInstance<
                        org.gradle.api.artifacts.component.ProjectComponentIdentifier
                    >()
                    check(projects.any { it.projectPath == ":kore-annotations" }) {
                        "compileClasspath debe resolver kore-annotations del checkout: ${'$'}components"
                    }
                    check(projects.any { it.projectPath == ":kore-output" }) {
                        "compileClasspath debe resolver kore-output del checkout: ${'$'}components"
                    }
                    val runtimes = setOf("kore", "kore-desktop", "kore-jvm")
                    check(projects.none { it.projectPath == ":kore" } && components.none {
                        val module = it.moduleVersion
                        module != null && module.group == "com.keltam.kore" && module.name in runtimes
                    }) {
                        "compileClasspath de domain contiene el runtime de Kore: ${'$'}components"
                    }
                }
            }
            tasks.named("check") { dependsOn(checkDomainClasspath) }
            """.trimIndent() + "\n",
        )
        fixture.moduleScript(app).appendText("application { mainClass.set(\"com.ejemplo.capas.MainKt\") }\n")

        fixture.writeJvmSource(
            domain,
            "NotesDomain.kt",
            """
            package com.ejemplo.capas.domain

            import com.keltam.kore.UseCase

            interface NotesRepository {
                fun firstNote(): String
            }

            @UseCase
            class ReadNoteUC(private val repository: NotesRepository) {
                operator fun invoke(): String = "Nota: " + repository.firstNote()
            }
            """,
        )
        fixture.writeJvmSource(
            data,
            "NotesRepositoryImpl.kt",
            """
            package com.ejemplo.capas.data

            import com.ejemplo.capas.domain.NotesRepository
            import com.keltam.kore.Repository

            @Repository
            class NotesRepositoryImpl : NotesRepository {
                override fun firstNote(): String = "desde data"
            }
            """,
        )
        fixture.writeJvmSource(
            ui,
            "NotesViewModel.kt",
            """
            package com.ejemplo.capas.ui

            import androidx.lifecycle.SavedStateHandle
            import com.ejemplo.capas.domain.ReadNoteUC
            import com.keltam.kore.Action
            import com.keltam.kore.KoreModel
            import com.keltam.kore.KoreViewModel
            import com.keltam.kore.UiEffect
            import com.keltam.kore.UiIntent
            import com.keltam.kore.UiState

            data class NotesState(val note: String = "") : UiState
            sealed interface NotesIntent : UiIntent {
                data object Refresh : NotesIntent
            }
            sealed interface NotesEffect : UiEffect

            @KoreModel
            class NotesViewModel(handle: SavedStateHandle, private val readNote: ReadNoteUC) :
                KoreViewModel<NotesState, NotesIntent, NotesEffect>(handle, { NotesState() }) {

                @Action(NotesIntent.Refresh::class)
                fun refresh() {
                    val note = firstNote()
                    setUiState { copy(note = note) }
                }

                fun firstNote(): String = readNote()
            }
            """,
        )
        fixture.writeJvmSource(
            app,
            "Main.kt",
            """
            package com.ejemplo.capas

            import androidx.lifecycle.SavedStateHandle
            import androidx.lifecycle.viewModelScope
            import com.ejemplo.capas.ui.NotesViewModel
            import kotlinx.coroutines.cancel
            import org.koin.core.context.stopKoin
            import org.koin.core.parameter.parametersOf

            fun main() {
                val app = startKore()
                try {
                    val model = app.koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }
                    try {
                        println(model.firstNote())
                    } finally {
                        model.viewModelScope.cancel()
                    }
                } finally {
                    stopKoin()
                }
            }
            """,
        )

        val result = runner(fixture, "$app:run", "check", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, result.task("$domain:compileKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$domain:checkDomainClasspath")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$app:run")?.outcome)
        assertContains(result.output, "Nota: desde data")
        modules.keys.forEach { module ->
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:koreCheckModules")?.outcome, module)
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:check")?.outcome, module)
        }
    }

    private fun File.writeJvmSource(module: String, name: String, source: String) {
        moduleScript(module).parentFile.resolve("src/main/kotlin/$name").apply {
            parentFile.mkdirs()
            writeText(source.trimIndent())
        }
    }

    private fun jvmAppFixture(withKoreBuild: Boolean = false): File = fixture(
        """
        plugins {
            id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
            id("com.google.devtools.ksp") version "$kspVersion"
            id("com.keltam.kore") version "$koreVersion"
            id("application")
        }
        group = "com.ejemplo.start"
        application { mainClass.set("com.ejemplo.start.MainKt") }
        repositories {
            google()
            mavenCentral()
        }
        """,
        withKoreBuild = withKoreBuild,
    )

    @Test
    fun `falla con instrucciones si KSP no esta en el classpath`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer) requiere KSP")
        assertContains(result.output, "Declara id(\"com.google.devtools.ksp\")")
    }

    @Test
    fun `carga sin AGP ni plugins de Kotlin o KSP`() {
        val fixture = fixture(
            """
            plugins {
                id("com.keltam.kore") version "$koreVersion"
            }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer) requiere KSP")
    }

    @Test
    fun `falla si una app no tiene paquete`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            group = ""
            kore { app() }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer): la app necesita un paquete")
    }

    @Test
    fun `Groovy configura app y exclusiones`() {
        val fixture = fixture(
            """
            plugins {
                id 'org.jetbrains.kotlin.jvm' version '$kotlinVersion'
                id 'com.google.devtools.ksp' version '$kspVersion'
                id 'com.keltam.kore' version '$koreVersion'
            }
            group = 'com.ejemplo.groovy'
            kore {
                app()
                exclude(':feature:notes', ':feature:about')
            }
            tasks.register('diagnose') {
                doLast {
                    println('kore.app=' + project.ksp.arguments['kore.app'])
                    println('kore.exclude=' + project.ksp.arguments['kore.exclude'])
                }
            }
            """,
            scriptName = "build.gradle",
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.exclude=:feature:notes,:feature:about")
    }

    @Test
    fun `las capas permiten el grafo y el chequeo reutiliza el configuration cache`() {
        val fixture = layeredFixture()
        val first = runner(fixture, "check", "--configuration-cache").build()
        val task = ":features:notes:ui:koreCheckModules"
        assertEquals(TaskOutcome.SUCCESS, first.task(task)?.outcome)
        assertEquals(TaskOutcome.SUCCESS, first.task(":apps:desktop:koreCheckModules")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, first.task(":features:notes:fixture:koreCheckModules")?.outcome)

        val second = runner(fixture, "check", "--configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(task)?.outcome)
        assertContains(second.output, "Reusing configuration cache.")
    }

    @Test
    fun `un modulo puede depender de si mismo en sus tests`() {
        val fixture = layeredFixture()
        listOf(":features:notes:domain", ":features:notes:data", ":features:notes:ui").forEach { module ->
            fixture.moduleScript(module).appendText("\ndependencies { testImplementation(project(\"$module\")) }\n")
        }
        val result = runner(fixture, "check").build()
        listOf(":features:notes:domain", ":features:notes:data", ":features:notes:ui").forEach { module ->
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:koreCheckModules")?.outcome)
        }
    }

    @Test
    fun `las capas rechazan dependencias entre modulos y fixtures en produccion`() {
        val cases = listOf(
            Triple(":features:notes:ui", ":features:about:ui", "Una feature no puede depender de ui ni de data"),
            Triple(":features:notes:data", ":features:about:data", "Una feature no puede depender de ui ni de data"),
            Triple(":features:notes:domain", ":features:notes:data", "domain solo puede depender del domain"),
            Triple(":apps:desktop", ":features:notes:fixture", "fixture solo se admite en configuraciones de test"),
            Triple(":core:http", ":features:notes:domain", "core no puede depender de features"),
            Triple(":navigation:routes", ":features:notes:domain", "navigation no puede depender de features"),
            Triple(":features:notes:fixture", ":features:about:domain", "fixture solo puede depender del domain de su feature"),
        )
        val fixture = layeredFixture()
        cases.forEach { (source, target, _) ->
            fixture.moduleScript(source).appendText("\ndependencies { implementation(project(\"$target\")) }\n")
        }
        cases.forEach { (source, target, rule) ->
            val result = runner(fixture, "$source:koreCheckModules").buildAndFail()
            val configuration = if (target.endsWith(":fixture")) "compileClasspath" else "implementation"
            assertContains(result.output, "Kore ($source): $configuration → $target. $rule")
        }
    }

    @Test
    fun `produccion tampoco puede heredar un fixture de test`() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":apps:desktop" to """
                    val desktopTestImplementation by configurations.creating
                    dependencies { add(desktopTestImplementation.name, project(":features:notes:fixture")) }
                    configurations.named("implementation") { extendsFrom(desktopTestImplementation) }
                """,
            ),
        )
        val result = runner(fixture, ":apps:desktop:koreCheckModules").buildAndFail()
        assertContains(result.output, "Kore (:apps:desktop): compileClasspath → :features:notes:fixture.")
        assertFalse("desktopTestImplementation →" in result.output)
    }

    @Test
    fun `produccion no puede heredar un fixture a traves de una configuracion intermedia`() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":apps:desktop" to """
                    dependencies { testImplementation(project(":features:notes:fixture")) }
                    val sharedDependencies by configurations.creating {
                        extendsFrom(configurations.getByName("testImplementation"))
                    }
                    configurations.named("compileClasspath") { extendsFrom(sharedDependencies) }
                """,
            ),
        )
        val task = ":apps:desktop:koreCheckModules"
        val diagnostic = "Kore (:apps:desktop): compileClasspath → :features:notes:fixture."
        val first = runner(fixture, task, "--configuration-cache").buildAndFail()
        assertContains(first.output, diagnostic)
        val second = runner(fixture, task, "--configuration-cache").buildAndFail()
        assertContains(second.output, "Reusing configuration cache.")
        assertContains(second.output, diagnostic)
    }

    @Test
    fun `la compilacion main de un target con Test en el nombre rechaza fixtures`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            group = "com.ejemplo.capas"
            kore { layer(com.keltam.kore.gradle.KoreLayer.App) }
            kotlin {
                jvm("desktopTestTarget")
                sourceSets.named("desktopTestTargetMain") {
                    dependencies { implementation(project(":features:notes:fixture")) }
                }
            }
            """,
        )
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":features:notes:fixture\")\n")
        fixture.resolve("features/notes/fixture").mkdirs()
        val result = runner(fixture, ":consumer:koreCheckModules").buildAndFail()
        assertContains(
            result.output,
            "Kore (:consumer): desktopTestTargetCompileClasspath → :features:notes:fixture. " +
                "fixture solo se admite en configuraciones de test.",
        )
    }

    @Test
    fun `Warn avisa y Off desactiva el chequeo`() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:ui" to """
                    kore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }
                    dependencies { testImplementation(project(":features:about:ui")) }
                """,
                ":features:notes:data" to """
                    kore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }
                    dependencies { implementation(project(":features:about:data")) }
                """,
            ),
        )
        val warnTask = ":features:notes:ui:koreCheckModules"
        val result = runner(
            fixture, warnTask, ":features:notes:data:koreCheckModules", "--configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, result.task(warnTask)?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":features:notes:data:koreCheckModules")?.outcome)
        assertContains(result.output, "testImplementation → :features:about:ui. Una feature no puede")
        assertFalse("implementation → :features:about:data" in result.output)
    }

    @Test
    fun `la capa configura dependencias KSP y Compose y los overrides resuelven el destino`() {
        val diagnostics = diagnostics("implementation", "ksp", "testImplementation")
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:domain" to diagnostics,
                ":features:notes:data" to "kore {\n    networking()\n}\n$diagnostics",
                ":features:notes:ui" to diagnostics,
                ":navigation:routes" to diagnostics,
                ":apps:desktop" to diagnostics,
                ":features:about:data" to """
                    kore {
                        layer(com.keltam.kore.gradle.KoreLayer.Domain)
                        feature("notes")
                    }
                    $diagnostics
                """,
                ":features:notes:fixture" to """
                    dependencies { implementation(project(":features:about:data")) }
                    $diagnostics
                """,
                ":core:http" to "kore { compose(); testing() }\n$diagnostics",
            ),
            omitDependencies = setOf(":features:about:data"),
        )
        val domain = runner(fixture, ":features:notes:domain:diagnose").build()
        assertContains(domain.output, "runtime=${coordinate("kore-annotations")},${coordinate("kore-output")},${coordinate("kore-sync")},io.insert-koin:koin-core:")
        assertFalse(domain.output.lineSequence().any { it.startsWith("runtime=") && coordinate("kore") in it })
        assertContains(domain.output, "processors=${coordinate("kore-compiler")}")
        assertContains(domain.output, "kore.app=false")

        val data = runner(fixture, ":features:notes:data:diagnose").build()
        assertContains(data.output, "runtime=:core:http,:features:notes:domain,${coordinate("kore-networking")},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertContains(data.output, "processors=${coordinate("kore-compiler")}")

        val ui = runner(fixture, ":features:notes:ui:diagnose").build()
        assertContains(ui.output, "${coordinate("kore-compose")},${coordinate("kore-navigation")},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertContains(ui.output, "kore.app=false")

        val app = runner(fixture, ":apps:desktop:diagnose", ":apps:desktop:generateKoreStart").build()
        assertContains(app.output, "${coordinate("kore-compose")},${coordinate("kore-navigation")},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertContains(app.output, "kore.app=true")
        assertContains(app.output, "kore.start=false")
        assertEquals(TaskOutcome.SUCCESS, app.task(":apps:desktop:generateKoreStart")?.outcome)

        val override = runner(
            fixture,
            ":features:about:data:diagnose",
            ":features:notes:fixture:diagnose",
            ":features:notes:fixture:koreCheckModules",
        ).build()
        assertContains(override.output, "runtime=${coordinate("kore-annotations")},${coordinate("kore-output")},${coordinate("kore-sync")},io.insert-koin:koin-core:")
        assertContains(override.output, "runtime=:features:about:data,:features:notes:domain,${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertEquals(TaskOutcome.SUCCESS, override.task(":features:notes:fixture:koreCheckModules")?.outcome)

        val navigation = runner(fixture, ":navigation:routes:diagnose").build()
        assertContains(navigation.output, "${coordinate("kore-annotations")},${coordinate("kore-sync")},io.insert-koin:koin-core:")
        val navigationRuntime = navigation.output.lineSequence().single { it.startsWith("runtime=") }
        assertFalse(coordinate("kore") in navigationRuntime)
        assertFalse(coordinate("kore-output") in navigationRuntime)

        val core = runner(fixture, ":core:http:diagnose").build()
        assertContains(core.output, "runtime=${coordinate("kore-compose")},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}")
        assertContains(core.output, "tests=${coordinate("kore-test")}")
    }

    @Test
    fun `un fixture JVM usa la capa y la feature declaradas por un destino KMP`() {
        val target = ":features:about:data"
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:fixture" to """
                    dependencies { implementation(project("$target")) }
                """,
            ),
        )
        val targetScript = fixture.moduleScript(target)
        targetScript.writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { jvm() }
            kore { layer(com.keltam.kore.gradle.KoreLayer.Domain) }
            """.trimIndent(),
        )
        val task = ":features:notes:fixture:koreCheckModules"
        val failure = runner(fixture, task).buildAndFail()
        assertContains(failure.output, "implementation → $target. fixture solo puede depender")

        targetScript.appendText("\nkore { feature(\"notes\") }\n")
        val success = runner(fixture, task).build()
        assertEquals(TaskOutcome.SUCCESS, success.task(task)?.outcome)
    }

    @Test
    fun `check valida el modulo con configuracion bajo demanda`() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:ui" to """
                    dependencies { implementation(project(":features:about:data")) }
                """,
            ),
        )
        fixture.resolve("gradle.properties").appendText("org.gradle.configureondemand=true\n")

        val result = runner(fixture, ":features:notes:ui:check").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":features:notes:ui:koreCheckModules")?.outcome)
        val report = fixture.resolve("features/notes/ui/build/reports/kore/modules.txt")
        assertContains(report.readText(), "implementation → :features:about:data. Una feature no puede")
    }

    @Test
    fun `app explicita fuera de apps rechaza fixtures en produccion`() {
        val fixture = layeredFixture()
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":composeApp\")\n")
        fixture.moduleScript(":composeApp").apply {
            parentFile.mkdirs()
            writeText(fixture.moduleScript(":features:notes:domain").readText())
            appendText(
                """
                kore { app() }
                dependencies { implementation(project(":features:notes:fixture")) }
                """.trimIndent(),
            )
        }

        val result = runner(fixture, ":composeApp:check").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":composeApp:koreCheckModules")?.outcome)
        assertContains(
            result.output,
            "Kore (:composeApp): compileClasspath → :features:notes:fixture. " +
                "fixture solo se admite en configuraciones de test.",
        )
    }

    @Test
    fun `feature en una ruta propia avisa si falta la capa`() {
        val fixture = jvmAppFixture()
        fixture.moduleScript(":consumer").appendText("\nkore { feature(\"notes\") }\n")

        val result = runner(fixture, ":consumer:tasks", "--all").build()
        assertContains(result.output, "Kore (:consumer): feature(...) requiere layer(...)")
        assertFalse("koreCheckModules" in result.output)
    }

    @Test
    fun `application en una ruta de feature requiere una capa app`() {
        val fixture = layeredFixture()
        val script = fixture.moduleScript(":features:notes:ui")
        script.writeText(script.readText().replace("plugins {", "plugins {\n    application"))

        val failure = runner(fixture, ":features:notes:ui:help").buildAndFail()
        assertContains(failure.output, "Declara kore { app() } o mueve el módulo a :apps:<nombre>.")

        script.appendText("\nkore { app() }\n")
        val success = runner(fixture, ":features:notes:ui:check").build()
        assertEquals(TaskOutcome.SUCCESS, success.task(":features:notes:ui:koreCheckModules")?.outcome)
    }

    @Test
    fun givenDesignModules_whenConfiguringKsp_thenPassesLayerAndMode() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        fixture.addDesignModule(":brand", "kore { design() }")
        val checks = diagnostics("implementation", "ksp", "testImplementation")
        fixture.moduleScript(":core:design").appendText("\n$checks\n")
        fixture.moduleScript(":brand").appendText("\n$checks\n")
        val ui = fixture.moduleScript(":features:notes:ui")
        ui.appendText("\n$checks\n")
        val result = runner(fixture, ":core:design:diagnose", ":brand:diagnose", ":features:notes:ui:diagnose").build()
        assertEquals(2, result.output.lineSequence().count { it == "kore.layer=design" })
        assertEquals(3, result.output.lineSequence().count { it == "kore.design=true" })
        assertContains(result.output, "kore.layer=ui")
        assertContains(result.output, "kore.designCheck=strict")

        ui.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n")
        assertContains(runner(fixture, ":features:notes:ui:diagnose").build().output, "kore.designCheck=warn")
        ui.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }\n")
        assertContains(runner(fixture, ":features:notes:ui:diagnose").build().output, "kore.designCheck=off")
    }

    @Test
    fun givenEvaluatedCustomDesignProject_whenCheckingUi_thenDiscoversItWithoutGradleProperty() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":brand", "kore { design() }")
        val ui = ":features:notes:ui"
        fixture.moduleScript(ui).appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")

        val result = runner(fixture, "$ui:diagnose", "--no-configure-on-demand", "--no-configuration-cache").build()

        assertContains(result.output, "kore.design=true")
    }

    @Test
    fun givenOnlyListedDesignProject_whenCompilingIt_thenChecksComponentDeclarations() {
        val fixture = layeredFixture(withKoreBuild = true)
        fixture.resolve("build.gradle.kts").writeText("allprojects { repositories { google(); mavenCentral() } }")
        fixture.addDesignModule(":brand")
        fixture.resolve("gradle.properties").appendText("kore.designModules=:brand\n")
        fixture.addMainSource(
            ":brand", "Composable.kt",
            "package androidx.compose.runtime\nannotation class Composable",
        )
        fixture.addMainSource(
            ":brand", "Badge.kt",
            """
            import androidx.compose.runtime.Composable
            data class BadgeColors(val text: Int)
            @Composable fun Badge(colors: BadgeColors) = Unit
            """.trimIndent(),
        )

        val result = runner(fixture, ":brand:compileKotlin").buildAndFail()

        assertContains(result.output, "Badge.kt:2 BadgeColors requiere @Immutable")
    }

    @Test
    fun givenConventionalDesignPath_whenOverridingLayerAndDisablingDesignCheck_thenUsesCoreRules() {
        val fixture = layeredFixture()
        fixture.addDesignModule(
            ":core:design",
            """
            kore {
                layer(com.keltam.kore.gradle.KoreLayer.Core)
                designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off
            }
            """.trimIndent(),
        )
        fixture.addImplementation(":core:http", ":core:design")
        fixture.moduleScript(":core:design").appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")

        val result = runner(fixture, ":core:design:diagnose", ":core:http:koreCheckModules").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":core:http:koreCheckModules")?.outcome)
        assertContains(result.output, "kore.layer=core")
        assertContains(result.output, "kore.designCheck=off")
        assertFalse("kore.design=true" in result.output)
    }

    @Test
    fun givenCustomDesignPath_whenConfiguringOnlyUi_thenActivatesDesignCheck() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":brand", "kore { design() }; error(\"No debe configurarse :brand\")")
        fixture.resolve("gradle.properties").appendText("kore.designModules=:brand\n")
        val ui = fixture.moduleScript(":features:notes:ui")
        ui.appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")
        val result = runner(fixture, ":features:notes:ui:diagnose", "--configure-on-demand", "--no-configuration-cache").build()
        assertContains(result.output, "kore.design=true")
    }

    @Test
    fun givenAndroidHostWithoutKsp_whenCheckingDesign_thenRespectsWarnStrictAndOff() {
        val message = "el design system requiere KSP"
        for (mode in listOf("Warn", "Strict", "Off")) {
            val fixture = androidFixture(
                """
                plugins {
                    id("com.android.application") version "$agpVersion"
                    id("com.keltam.kore") version "$koreVersion"
                }
                android {
                    ${androidSdkConfig("com.ejemplo.android", app = true)}
                }
                kore {
                    androidHost("com.ejemplo.shared")
                    designCheck = com.keltam.kore.gradle.KoreModuleCheck.$mode
                }
                tasks.register("assertNoKsp") {
                    val hasKsp = pluginManager.hasPlugin("com.google.devtools.ksp")
                    doLast { check(!hasKsp) }
                }
                """,
            )
            fixture.resolve("core/design").mkdirs()
            fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":core:design\")\n")
            val build = runner(fixture, ":consumer:assertNoKsp", "--configure-on-demand", "--no-configuration-cache")
            val result = if (mode == "Strict") build.buildAndFail() else build.build()
            if (mode == "Off") assertFalse(message in result.output)
            else assertContains(result.output, message)
            if (mode != "Strict") assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:assertNoKsp")?.outcome)
        }
    }

    @Test
    fun givenAllowedDesignDependencies_whenCheckingModules_thenAcceptsThem() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        fixture.addDesignModule(":brands", "kore { design() }")
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":bom\")\n")
        fixture.moduleScript(":bom").apply {
            parentFile.mkdirs()
            writeText("plugins { `java-platform` }")
        }
        fixture.moduleScript(":core:design").appendText("\ndependencies { implementation(platform(project(\":bom\"))) }\n")
        val edges = mapOf(
            ":features:notes:ui" to listOf(":core:design"),
            ":apps:desktop" to listOf(":core:design"),
            ":navigation:routes" to listOf(":core:design"),
            ":core:design" to listOf(":core:http", ":brands", ":consumer"),
        )
        edges.forEach { (source, targets) ->
            targets.forEach { fixture.addImplementation(source, it) }
        }
        val tasks = edges.keys.map { "$it:koreCheckModules" }
        val result = runner(fixture, tasks.first(), *tasks.drop(1).toTypedArray()).build()
        tasks.forEach { assertEquals(TaskOutcome.SUCCESS, result.task(it)?.outcome) }
    }

    @Test
    fun givenForbiddenDesignDependencies_whenCheckingModules_thenRejectsThem() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        val forbiddenConsumers = listOf(
            ":features:notes:domain", ":features:notes:data", ":features:notes:fixture", ":core:http",
        )
        val forbiddenTargets = forbiddenConsumers.take(3) + listOf(
            ":features:notes:ui", ":apps:desktop", ":navigation:routes",
        )
        forbiddenConsumers.forEach { fixture.addImplementation(it, ":core:design") }
        forbiddenTargets.forEach { fixture.addImplementation(":core:design", it) }
        val sources = forbiddenConsumers + ":core:design"
        sources.forEach { source ->
            fixture.moduleScript(source).appendText(
                "\nkore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n",
            )
        }
        val tasks = sources.map { "$it:koreCheckModules" }
        val result = runner(fixture, tasks.first(), *tasks.drop(1).toTypedArray()).build()
        for (source in forbiddenConsumers) {
            assertContains(result.output, "Kore ($source): implementation → :core:design.")
            val layer = if (source == ":core:http") "core" else source.substringAfterLast(':')
            assertContains(result.output, "$layer no puede depender de design.")
        }
        for (target in forbiddenTargets) {
            assertContains(result.output, "Kore (:core:design): implementation → $target. design solo puede depender")
        }
    }

    @Test
    fun givenUiDependingOnData_whenCheckingModules_thenListsDesignAsAllowed() {
        val fixture = layeredFixture()
        val ui = ":features:notes:ui"
        fixture.addImplementation(ui, ":features:notes:data")

        val result = runner(fixture, "$ui:koreCheckModules").buildAndFail()

        assertContains(result.output, "ui solo puede depender de domain, core, navigation y design.")
    }

    @Test
    fun givenKmpDesignCheck_whenCompilingDesktop_thenChecksOnlyCommonMain() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories { google(); mavenCentral() }
            group = "com.ejemplo.kmp"
            kotlin {
                jvm("desktop")
                js { nodejs() }
                sourceSets.getByName("commonMain").dependencies {
                    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
                }
            }
            kore { app() }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("core/design").mkdirs()
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":core:design\")\n")
        val consumer = fixture.moduleScript(":consumer").parentFile
        val common = consumer.resolve("src/commonMain/kotlin/Shared.kt")
        val desktop = consumer.resolve("src/desktopMain/kotlin/Desktop.kt")
        val importColor = "import androidx.compose.ui.graphics.Color"
        common.parentFile.mkdirs()
        desktop.parentFile.mkdirs()
        common.writeText("$importColor\nval sharedInk = Color.Black")
        desktop.writeText("$importColor\nval desktopInk = Color.White")

        val task = ":consumer:compileKotlinDesktop"
        val invalid = runner(fixture, task).buildAndFail()
        assertContains(invalid.output, "Shared.kt:2 Color.Black fija un color")
        assertFalse("Color.White fija un color" in invalid.output, invalid.output)

        common.writeText("$importColor\nval sharedInk = Color.Transparent")
        val valid = runner(fixture, task).build()
        assertEquals(TaskOutcome.SUCCESS, valid.task(task)?.outcome)
    }

    @Test
    fun givenThemeRolesAndLiteralColors_whenCompilingUi_thenRespectsDesignMode() {
        val fixture = layeredFixture(withKoreBuild = true)
        fixture.resolve("build.gradle.kts").writeText("allprojects { repositories { google(); mavenCentral() } }")
        fixture.addDesignModule(":core:design")
        fixture.moduleScript(":core:design").appendText(
            """dependencies { implementation("org.jetbrains.compose.ui:ui:$composeVersion") }""" + "\n",
        )
        fixture.addMainSource(
            ":core:design", "Theme.kt",
            """
            package example.design
            import androidx.compose.ui.graphics.Color
            object DemoTheme { val colors = Colors() }
            class Colors { val textPrimary = Color.Black }
            """.trimIndent(),
        )
        val good = ":features:notes:ui"
        val bad = ":features:about:ui"
        fixture.addImplementation(good, ":core:design")
        fixture.addImplementation(bad, ":core:design")
        fixture.addMainSource(good, "Screen.kt", "import example.design.DemoTheme\nval ink = DemoTheme.colors.textPrimary")
        fixture.addMainSource(bad, "Screen.kt", "import androidx.compose.ui.graphics.Color\nval ink = Color.Black")

        val notesDomain = ":features:notes:domain"
        val aboutDomain = ":features:about:domain"
        fixture.addMainSource(notesDomain, "Note.kt", "package example.notes\nclass Note")
        fixture.addMainSource(
            aboutDomain, "About.kt",
            """
            package example.about
            import example.notes.Note
            class About(val note: Note)
            """.trimIndent(),
        )

        val valid = runner(fixture, "$good:compileKotlin", "$aboutDomain:compileKotlin", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, valid.task("$good:compileKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, valid.task("$aboutDomain:compileKotlin")?.outcome)
        val invalid = runner(fixture, "$bad:compileKotlin").buildAndFail()
        assertContains(invalid.output, "Screen.kt:2 Color.Black fija un color")

        val script = fixture.moduleScript(bad)
        script.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n")
        val warn = runner(fixture, "$bad:compileKotlin").build()
        assertContains(warn.output, "Screen.kt:2 Color.Black fija un color")

        script.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }\n")
        val off = runner(fixture, "$bad:compileKotlin").build()
        assertFalse("Color.Black fija un color" in off.output)
    }

    private fun File.addDesignModule(path: String, declaration: String = "") {
        resolve("settings.gradle.kts").appendText("\ninclude(\"$path\")\n")
        val script = moduleScript(path)
        script.parentFile.mkdirs()
        script.writeText(moduleScript(":core:http").readText() + "\n$declaration\n")
    }

    private fun File.addImplementation(from: String, to: String) {
        moduleScript(from).appendText("\ndependencies { implementation(project(\"$to\")) }\n")
    }

    private fun File.addMainSource(module: String, name: String, code: String) {
        moduleScript(module).parentFile.resolve("src/main/kotlin/$name").apply {
            parentFile.mkdirs()
            writeText(code)
        }
    }

    private fun layeredFixture(
        extra: Map<String, String> = emptyMap(),
        omitDependencies: Set<String> = emptySet(),
        withKoreBuild: Boolean = false,
    ): File = fixture("", withKoreBuild = withKoreBuild).apply {
        val modules = linkedMapOf(
            ":features:notes:domain" to emptyList(),
            ":features:about:domain" to listOf(":features:notes:domain"),
            ":features:notes:data" to listOf(":features:notes:domain", ":core:http"),
            ":features:about:data" to listOf(":features:about:domain", ":features:notes:domain"),
            ":features:notes:ui" to listOf(":features:notes:domain", ":navigation:routes", ":core:http"),
            ":features:about:ui" to listOf(":features:about:domain", ":features:notes:domain"),
            ":features:notes:fixture" to listOf(":features:notes:domain"),
            ":apps:desktop" to listOf(":features:notes:data", ":features:notes:ui", ":features:about:ui"),
            ":core:http" to emptyList(),
            ":navigation:routes" to listOf(":core:http"),
        )
        resolve("settings.gradle.kts").appendText(modules.keys.joinToString("") { "\ninclude(\"$it\")" })
        modules.forEach { (module, dependencies) ->
            val script = moduleScript(module)
            script.parentFile.mkdirs()
            // Las capas con el mismo nombre tienen coordenadas distintas en cada feature.
            val parentPackage = module.removePrefix(":").substringBeforeLast(':').replace(':', '.')
            script.writeText(
                """
                plugins {
                    id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                    id("com.google.devtools.ksp") version "$kspVersion"
                    id("com.keltam.kore") version "$koreVersion"
                }
                group = "com.ejemplo.capas.$parentPackage"
                // Comprueba el enganche a check sin compilar ni resolver artefactos de la fase 1.
                tasks.named("check") { setDependsOn(emptyList<Any>()) }
                """.trimIndent() + "\n",
            )
            if (module !in omitDependencies) {
                script.appendText(dependencies.joinToString("") { "dependencies { implementation(project(\"$it\")) }\n" })
            }
            script.appendText(extra[module].orEmpty().trimIndent() + "\n")
        }
        moduleScript(":features:notes:ui").appendText(
            "dependencies { testImplementation(project(\":features:notes:fixture\")) }\n",
        )
    }

    private fun File.moduleScript(path: String): File =
        resolve(path.removePrefix(":").replace(':', '/')).resolve("build.gradle.kts")

    private fun coordinate(artifact: String) = "com.keltam.kore:$artifact:$koreVersion"

    private fun fixture(
        script: String,
        withKoreProject: Boolean = false,
        scriptName: String = "build.gradle.kts",
        withKoreBuild: Boolean = false,
    ): File =
        temporaryFolder.newFolder().apply {
            val modules = if (withKoreProject) """include(":kore")""" else ""
            val repository = System.getProperty("testPluginRepository")
            // Los fixtures con withKoreBuild compilan Kore y corren KSP en el daemon de TestKit.
            resolve("gradle.properties").writeText(
                "org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8\n",
            )
            resolve("settings.gradle.kts").writeText(
                """
                pluginManagement {
                    repositories {
                        maven {
                            url = uri("$repository")
                            content { includeGroup("com.keltam.kore") }
                            metadataSources {
                                mavenPom()
                                ignoreGradleMetadataRedirection()
                            }
                        }
                        gradlePluginPortal()
                        mavenCentral()
                        google()
                    }
                }
                rootProject.name = "consumer-build"
                include(":consumer")
                $modules
                """.trimIndent(),
            )
            if (withKoreBuild) {
                val koreBuild = File(System.getProperty("koreBuild")).toURI().toASCIIString()
                resolve("settings.gradle.kts").appendText(
                    """

                    includeBuild(uri("$koreBuild")) {
                        dependencySubstitution {
                            substitute(module("com.keltam.kore:kore")).using(project(":kore"))
                            substitute(module("com.keltam.kore:kore-annotations")).using(project(":kore-annotations"))
                            substitute(module("com.keltam.kore:kore-output")).using(project(":kore-output"))
                            substitute(module("com.keltam.kore:kore-sync")).using(project(":kore-sync"))
                            substitute(module("com.keltam.kore:kore-compose")).using(project(":kore-compose"))
                            substitute(module("com.keltam.kore:kore-navigation")).using(project(":kore-navigation"))
                            substitute(module("com.keltam.kore:kore-driver")).using(project(":kore-driver"))
                            substitute(module("com.keltam.kore:kore-mcp")).using(project(":kore-mcp"))
                            substitute(module("com.keltam.kore:kore-compiler")).using(project(":kore-compiler"))
                        }
                    }
                    """.trimIndent().let { "\n$it\n" },
                )
            }
            val consumer = resolve("consumer").apply { mkdirs() }
            consumer.resolve(scriptName).writeText(script.trimIndent())
            if (withKoreProject) {
                resolve("kore").mkdirs()
                consumer.resolve("src/commonMain/kotlin/Sample.kt").apply {
                    parentFile.mkdirs()
                    writeText("class Sample")
                }
                consumer.resolve("src/jvmMain/kotlin/Platform.kt").apply {
                    parentFile.mkdirs()
                    writeText("class Platform")
                }
            }
        }

    private fun runner(fixture: File, task: String, vararg arguments: String): GradleRunner = GradleRunner.create()
        .withProjectDir(fixture)
        .withArguments(listOf(task, "--stacktrace") + arguments.ifEmpty { arrayOf("--no-configuration-cache") })

    private fun diagnostics(runtime: String, processors: String, tests: String): String = """
        fun coordinates(configuration: String): String =
            configurations.getByName(configuration).dependencies.map { dependency ->
                when (dependency) {
                    is org.gradle.api.artifacts.ProjectDependency -> dependency.path
                    else -> "${'$'}{dependency.group}:${'$'}{dependency.name}:${'$'}{dependency.version}"
                }
            }.sorted().joinToString(",")

        tasks.register("diagnose") {
            doLast {
                println("runtime=${'$'}{coordinates("$runtime")}")
                println("processors=${'$'}{coordinates("$processors")}")
                println("tests=${'$'}{coordinates("$tests")}")
                project.extensions.getByType<com.google.devtools.ksp.gradle.KspExtension>()
                    .arguments.toSortedMap().forEach { (key, value) -> println("${'$'}key=${'$'}value") }
            }
        }
    """.trimIndent()
}
