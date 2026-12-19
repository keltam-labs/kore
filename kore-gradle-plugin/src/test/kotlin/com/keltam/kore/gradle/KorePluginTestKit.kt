package com.keltam.kore.gradle

import org.gradle.testkit.runner.GradleRunner
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties

/** Proyectos temporales y tareas de Gradle compartidos por las pruebas del plugin. */
internal open class KorePluginTestKit {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    protected val kotlinVersion = System.getProperty("kotlinVersion")
    protected val kspVersion = System.getProperty("kspVersion")
    protected val koreVersion = System.getProperty("koreVersion")
    protected val agpVersion = System.getProperty("agpVersion")
    protected val composeVersion = System.getProperty("composeVersion")

    protected fun androidSdkConfig(
        namespace: String,
        app: Boolean = false,
    ): String = """
        namespace = "$namespace"
        compileSdk {
            version = release(${System.getProperty("androidCompileSdk")}) {
                minorApiLevel = ${System.getProperty("androidCompileSdkMinor")}
            }
        }
        ${if (app) "defaultConfig { minSdk = " else "minSdk = ("}${System.getProperty(
        "androidMinSdk",
    )}${if (app) " }" else ")"}
        """.trimIndent()

    protected fun androidFixture(
        script: String,
        withKoreBuild: Boolean = false,
    ): File {
        val koreBuild = File(System.getProperty("koreBuild"))
        val localProperties = Properties()
        val localFile = koreBuild.resolve("local.properties")
        if (localFile.isFile) {
            localFile.inputStream().use { localProperties.load(it) }
        }
        val sdk = sequenceOf(
            System.getenv("ANDROID_HOME"),
            System.getenv("ANDROID_SDK_ROOT"),
            localProperties.getProperty("sdk.dir"),
        ).filterNotNull()
            .filter { it.isNotBlank() }
            .map { koreBuild.resolve(it) }
            .firstOrNull { it.isDirectory }
        assumeNotNull(sdk)

        return fixture(
            script,
            withKoreBuild = withKoreBuild,
        ).apply {
            val properties = Properties().apply { setProperty("sdk.dir", checkNotNull(sdk).absolutePath) }
            resolve("local.properties").outputStream().use { properties.store(it, null) }
        }
    }

    protected fun File.writeJvmSource(
        module: String,
        name: String,
        source: String,
    ) {
        moduleScript(module).parentFile.resolve("src/main/kotlin/$name").apply {
            parentFile.mkdirs()
            writeText(source.trimIndent())
        }
    }

    protected fun jvmAppFixture(withKoreBuild: Boolean = false): File = fixture(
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

    protected fun File.addDesignModule(
        path: String,
        declaration: String = "",
    ) {
        resolve("settings.gradle.kts").appendText("\ninclude(\"$path\")\n")
        val script = moduleScript(path)
        script.parentFile.mkdirs()
        script.writeText(moduleScript(":core:http").readText() + "\n$declaration\n")
    }

    protected fun File.addImplementation(
        from: String,
        to: String,
    ) {
        moduleScript(from).appendText("\ndependencies { implementation(project(\"$to\")) }\n")
    }

    protected fun File.addMainSource(
        module: String,
        name: String,
        code: String,
    ) {
        moduleScript(module).parentFile.resolve("src/main/kotlin/$name").apply {
            parentFile.mkdirs()
            writeText(code)
        }
    }

    protected fun layeredFixture(
        extra: Map<String, String> = emptyMap(),
        omitDependencies: Set<String> = emptySet(),
        withKoreBuild: Boolean = false,
    ): File = fixture(
        "",
        withKoreBuild = withKoreBuild,
    ).apply {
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
                kore { formatting = false }
                tasks.named("check") { setDependsOn(emptyList<Any>()) }
                """.trimIndent() + "\n",
            )
            if (module !in omitDependencies) {
                script.appendText(
                    dependencies.joinToString("") { "dependencies { implementation(project(\"$it\")) }\n" },
                )
            }
            script.appendText(extra[module].orEmpty().trimIndent() + "\n")
        }
        moduleScript(":features:notes:ui").appendText(
            "dependencies { testImplementation(project(\":features:notes:fixture\")) }\n",
        )
    }

    protected fun File.moduleScript(path: String): File =
        resolve(path.removePrefix(":").replace(':', '/')).resolve("build.gradle.kts")

    protected fun coordinate(artifact: String) = "com.keltam.kore:$artifact:$koreVersion"

    protected fun fixture(
        script: String,
        withKoreProject: Boolean = false,
        scriptName: String = "build.gradle.kts",
        withKoreBuild: Boolean = false,
    ): File = temporaryFolder.newFolder().apply {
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
                """.trimIndent().let {
                    "\n$it\n"
                },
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

    protected fun runner(
        fixture: File,
        task: String,
        vararg arguments: String,
    ): GradleRunner = GradleRunner
        .create()
        .withProjectDir(fixture)
        .withArguments(listOf(task, "--stacktrace") + arguments.ifEmpty { arrayOf("--no-configuration-cache") })

    protected fun diagnostics(
        runtime: String,
        processors: String,
        tests: String,
    ): String = """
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
