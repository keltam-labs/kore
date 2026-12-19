package com.keltam.kore.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaLauncher
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

private const val SPEC_MAIN = "KoreSpecMain"
private const val SPEC_PACKAGE = "com.keltam.kore.spec"

/** Genera el punto de entrada que ejecuta únicamente la exportación del spec. */
@DisableCachingByDefault(because = "Genera un solo archivo de texto pequeño")
abstract class GenerateKoreSpecMain : DefaultTask() {
    @get:Input
    abstract val appPackage: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val file = outputDirectory.file("$SPEC_MAIN.java").get().asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package $SPEC_PACKAGE;

            public final class $SPEC_MAIN {
                public static void main(String[] args) throws java.io.UnsupportedEncodingException {
                    java.io.PrintStream output = new java.io.PrintStream(System.out, true, "UTF-8");
                    System.setOut(System.err);
                    output.println(${appPackage.get()}.KoreModulesKt.koreSpecToJson());
                }
            }
            """.trimIndent() + "\n",
        )
    }
}

/** Ejecuta el exportador en una JVM con el classpath de la app. */
@DisableCachingByDefault(because = "Ejecuta constructores de grafos de la app")
abstract class ExportKoreSpec
    @Inject
    constructor(
        private val exec: ExecOperations,
    ) : DefaultTask() {
        @get:Classpath
        abstract val runtimeClasspath: ConfigurableFileCollection

        @get:Nested
        abstract val launcher: Property<JavaLauncher>

        @get:OutputFile
        abstract val specFile: RegularFileProperty

        @TaskAction
        fun export() {
            val output = ByteArrayOutputStream()
            exec.javaexec {
                it.executable(launcher.get().executablePath.asFile)
                it.classpath(runtimeClasspath)
                it.mainClass.set("$SPEC_PACKAGE.$SPEC_MAIN")
                it.standardOutput = output
            }
            val file = specFile.get().asFile
            file.parentFile.mkdirs()
            val temporary = Files.createTempFile(file.parentFile.toPath(), ".kore-spec-", ".json")
            try {
                Files.write(temporary, output.toByteArray())
                Files.move(
                    temporary,
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

/** Informa la ruta aunque la exportación ya esté al día. */
@DisableCachingByDefault(because = "Solo informa la ruta del spec")
abstract class ReportKoreSpec : DefaultTask() {
    @get:Internal
    abstract val specFile: RegularFileProperty

    @TaskAction
    fun report() {
        logger.quiet("kore-spec: ${specFile.get().asFile.absolutePath}")
    }
}

internal fun Project.registerJvmKoreSpec(appPackage: String) {
    registerKoreSpec(appPackage, extensions.getByType(KotlinJvmProjectExtension::class.java).target)
}

internal fun Project.registerMultiplatformKoreSpec(appPackage: String) {
    val target = extensions
        .getByType(KotlinMultiplatformExtension::class.java)
        .targets
        .filter { it.platformType == KotlinPlatformType.jvm && !it.isMultiplatformAndroidIfPresent(this) }
        .minWithOrNull(compareBy({ it.name != "desktop" }, { it.name }))
    if (target == null) {
        registerKoreSpecWithoutJvm()
    } else {
        registerKoreSpec(appPackage, target)
    }
}

internal fun Project.registerKoreSpecWithoutJvm() {
    tasks.register("koreSpec") {
        it.group = "documentation"
        it.description = "Informa que la app carece de target JVM para exportar el Kore spec."
        it.doLast { task -> task.logger.quiet("kore-spec: sin-jvm") }
    }
}

private fun Project.registerKoreSpec(
    appPackage: String,
    target: KotlinTarget,
) {
    val compilation = target.compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME)
    val main = tasks.register("generateKoreSpecMain", GenerateKoreSpecMain::class.java) {
        it.appPackage.set(appPackage)
        it.outputDirectory.set(layout.buildDirectory.dir("generated/kore/spec/java"))
    }
    val toolchains = extensions.getByType(JavaToolchainService::class.java)
    val java = extensions.findByType(JavaPluginExtension::class.java)
    val version = compilation.compileTaskProvider.map {
        (it as KotlinCompile).kotlinJavaToolchain.javaVersion.get()
    }
    val compiler = if (java != null) {
        toolchains.compilerFor(java.toolchain)
    } else {
        toolchains.compilerFor {
            it.languageVersion.set(version.map { value -> JavaLanguageVersion.of(value.majorVersion) })
        }
    }
    val launcher = if (java != null) {
        toolchains.launcherFor(java.toolchain)
    } else {
        toolchains.launcherFor {
            it.languageVersion.set(version.map { value -> JavaLanguageVersion.of(value.majorVersion) })
        }
    }
    val compile = tasks.register("compileKoreSpecMain", JavaCompile::class.java) {
        it.source(main.flatMap { task -> task.outputDirectory })
        it.classpath = compilation.output.classesDirs + compilation.compileDependencyFiles
        it.destinationDirectory.set(layout.buildDirectory.dir("classes/kore/spec"))
        it.javaCompiler.set(compiler)
        it.options.encoding = "UTF-8"
        it.options.compilerArgs.add("-proc:none")
    }
    val export = tasks.register("exportKoreSpec", ExportKoreSpec::class.java) {
        it.runtimeClasspath.from(
            compile.flatMap { task -> task.destinationDirectory },
            compilation.output.allOutputs,
            compilation.runtimeDependencyFiles,
        )
        it.launcher.set(launcher)
        it.specFile.set(layout.buildDirectory.file("kore/kore-spec.json"))
    }
    tasks.register("koreSpec", ReportKoreSpec::class.java) {
        it.group = "documentation"
        it.description = "Exporta el Kore spec de la app e informa su ruta."
        it.dependsOn(export)
        it.specFile.set(export.flatMap { task -> task.specFile })
    }
}
