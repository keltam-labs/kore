package com.gucodero.kore.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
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
    private val ktorfitVersion = System.getProperty("ktorfitVersion")
    private val agpVersion = System.getProperty("agpVersion")

    @Test
    fun `JVM infiere application y aplica KSP desde el classpath`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion" apply false
                id("com.gucodero.kore") version "$koreVersion"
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
        assertContains(result.output, "runtime=${listOf(coordinate("kore"), coordinate("kore-compose")).sorted().joinToString(",")}")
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
                id("com.gucodero.kore") version "$koreVersion"
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.moduleId=:consumer")
        assertFalse(result.output.lineSequence().any { it.startsWith("kore.app=") || it.startsWith("kore.start=") })
        val tasks = runner(fixture, ":consumer:tasks", "--all").build()
        assertFalse("generateKoreStart" in tasks.output)
    }

    @Test
    fun `KMP configura commonMain y usa Maven aunque exista un proyecto kore`() {
        val fixture = fixture(
            """
            plugins {
                id("com.gucodero.kore") version "$koreVersion"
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
                ktorfit()
                testing()
            }
            ${diagnostics("commonMainImplementation", "kspCommonMainMetadata", "commonTestImplementation")}
            tasks.named("diagnose") {
                doLast {
                    val generated = layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin").get().asFile
                    check(generated in kotlin.sourceSets.getByName("commonMain").kotlin.srcDirs)
                    for (taskName in listOf("compileKotlinJvm", "kspKotlinJvm")) {
                        val compilationTask = tasks.named(taskName).get()
                        check("kspCommonMainKotlinMetadata" in compilationTask.dependsOn)
                    }
                }
            }
            """,
            withKoreProject = true,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        val runtime = listOf(coordinate("kore"), coordinate("kore-ktorfit")).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        val ktorfit = "de.jensklingenberg.ktorfit:ktorfit-ksp:$ktorfitVersion"
        assertContains(result.output, "processors=${coordinate("kore-compiler")},$ktorfit")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.package=com.ejemplo.kmp")
    }

    @Test
    fun `la importacion KMP genera el arranque en el paquete configurado sin compilar`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.gucodero.kore") version "$koreVersion"
            }
            kotlin { jvm() }
            kore {
                app()
                packageName.set("com.ejemplo.sync")
            }
            """,
        )

        val result = runner(fixture, ":consumer:prepareKotlinIdeaImport").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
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
                id("com.gucodero.kore") version "$koreVersion"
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
                id("com.gucodero.kore") version "$koreVersion"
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

                import org.koin.core.context.stopKoin

                fun main() {
                    startKore()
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

    private fun jvmAppFixture(withKoreBuild: Boolean = false): File = fixture(
        """
        plugins {
            id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
            id("com.google.devtools.ksp") version "$kspVersion"
            id("com.gucodero.kore") version "$koreVersion"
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
                id("com.gucodero.kore") version "$koreVersion"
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
                id("com.gucodero.kore") version "$koreVersion"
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
                id("com.gucodero.kore") version "$koreVersion"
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
                id 'com.gucodero.kore' version '$koreVersion'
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

    private fun coordinate(artifact: String) = "com.gucodero.kore:$artifact:$koreVersion"

    private fun fixture(
        script: String,
        withKoreProject: Boolean = false,
        scriptName: String = "build.gradle.kts",
        withKoreBuild: Boolean = false,
    ): File =
        temporaryFolder.newFolder().apply {
            val modules = if (withKoreProject) """include(":kore")""" else ""
            val repository = System.getProperty("testPluginRepository")
            resolve("settings.gradle.kts").writeText(
                """
                pluginManagement {
                    repositories {
                        maven {
                            url = uri("$repository")
                            content { includeGroup("com.gucodero.kore") }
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
                            substitute(module("com.gucodero.kore:kore")).using(project(":kore"))
                            substitute(module("com.gucodero.kore:kore-compiler")).using(project(":kore-compiler"))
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
