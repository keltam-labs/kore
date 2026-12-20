package com.keltam.kore.gradle

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.UnknownPluginException
import org.gradle.api.tasks.TaskProvider
import org.gradle.util.GradleVersion
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.util.Properties

/**
 * Configura Kore y valida las dependencias entre capas.
 * Requiere Gradle 9.6.0 o posterior, el mínimo de AGP 9.5 usado en el catálogo.
 */
class KorePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val currentGradle = GradleVersion.current()
        if (currentGradle < GradleVersion.version(MINIMUM_GRADLE)) {
            throw GradleException(
                "Kore (${project.path}) requiere Gradle $MINIMUM_GRADLE o posterior. " +
                    "Versión actual: ${currentGradle.version}. Actualiza el Gradle Wrapper.",
            )
        }
        val kore = project.extensions.create("kore", KoreExtension::class.java)
        val plugins = project.pluginManager
        listOf(KOTLIN_JVM, KOTLIN_MULTIPLATFORM, ANDROID_APP).forEach { id ->
            plugins.withPlugin(id) {
                plugins.apply(NamedArgumentsPlugin::class.java)
                project.configureMocks(kore)
                project.configureKoreFormatting(kore, versions)
            }
        }
        val androidClasspaths = mutableSetOf<String>()
        AndroidModuleClasspaths.register(project, androidClasspaths)

        if (!plugins.hasPlugin(KSP)) {
            try {
                plugins.apply(KSP)
            } catch (_: UnknownPluginException) {
                // Todavía puede aplicarlo otro plugin antes de que termine la configuración.
            }
        }

        var androidStart: TaskProvider<GenerateKoreStart>? = null
        plugins.withPlugin(ANDROID_APP) {
            val start = project.registerStart()
            AndroidKoreStart.addGeneratedSources(project, start, kore, versions.getProperty("koreVersion"))
            androidStart = start
        }

        var compilation: Configurations? = null
        plugins.withPlugin(KSP) {
            plugins.withPlugin(KOTLIN_JVM) {
                compilation = Configurations("implementation", "ksp", "testImplementation")
                    .also { project.addKoreDependency(it.processor, "kore-compiler") }
            }
            plugins.withPlugin(KOTLIN_MULTIPLATFORM) {
                val sourceSets = project.extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets
                val commonMain = sourceSets.getByName("commonMain")
                commonMain.kotlin.srcDir(project.layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin"))
                compilation = Configurations(
                    commonMain.implementationConfigurationName,
                    "kspCommonMainMetadata",
                    sourceSets.getByName("commonTest").implementationConfigurationName,
                ).also { project.addKoreDependency(it.processor, "kore-compiler") }
                val metadataTasks = project.tasks
                    .withType(KspAATask::class.java)
                    .matching { it.name == KSP_METADATA_TASK }
                project.tasks.configureEach { task ->
                    if (task.name != KSP_METADATA_TASK &&
                        (task is KotlinCompilationTask<*> || task.name.startsWith("ksp"))
                    ) {
                        task.dependsOn(metadataTasks)
                    }
                }
            }
        }

        project.afterEvaluate { evaluated ->
            evaluated.configureOptions(kore, compilation, androidStart)
        }
        project.gradle.projectsEvaluated {
            if (plugins.hasPlugin(KOTLIN_MULTIPLATFORM)) {
                project.configureJvmBackedKsp()
            }
        }
        project.configureModuleCheck(kore, androidClasspaths)
        project.configureDesignCheck(kore) {
            project.addKoreDependency("ksp", "kore-compiler")
            project.addKoreDependency("implementation", "kore-annotations")
        }
    }

    private fun Project.configureJvmBackedKsp() {
        val targets = extensions
            .getByType(KotlinMultiplatformExtension::class.java)
            .targets
            .filter { it.platformType != KotlinPlatformType.common }
        val hasAndroidKmp = pluginManager.hasPlugin("com.android.kotlin.multiplatform.library")
        val (android, others) = targets.partition {
            it.platformType == KotlinPlatformType.androidJvm || (hasAndroidKmp && it.isMultiplatformAndroidTarget())
        }
        if (android.isEmpty() || others.isEmpty() || others.any { it.platformType != KotlinPlatformType.jvm }) {
            return
        }

        // K2 necesita las declaraciones generadas en el fragmento de commonMain.
        val jvm = others.first().compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME)
        val classpath = jvm.compileDependencyFiles

        // Consultar las opciones desde la tarea de compilación introduciría una dependencia circular.
        @Suppress("DEPRECATION")
        val options = jvm.compilerOptions.options as KotlinJvmCompilerOptions
        val javaHome = file(System.getProperty("java.home"))
        val javaVersion = Runtime.version().feature()
        // KGP puede omitir la compilación de metadatos si todos los targets son del mismo tipo.
        tasks.withType(KspAATask::class.java).matching { it.name == KSP_METADATA_TASK }.configureEach { task ->
            task.kspConfig.apply {
                platformType.set(KotlinPlatformType.jvm)
                libraries.setFrom(classpath)
                // sourceRoots ya contiene commonMain y excluye la salida de la tarea.
                commonSourceRoots.setFrom()
                jdkHome.set(javaHome)
                jdkVersion.set(javaVersion)
                jvmTarget.set(options.jvmTarget.map { it.target }.orElse(JvmTarget.JVM_1_8.target))
                jvmDefaultMode.set(
                    options.jvmDefault.map { it.compilerArgument }.orElse(JvmDefaultMode.ENABLE.compilerArgument),
                )
                // KSP solo configura snapshots de clases para sus compilaciones JVM originales.
                incremental.set(false)
            }
        }
    }

    private fun Project.configureOptions(
        kore: KoreExtension,
        compilation: Configurations?,
        androidStart: TaskProvider<GenerateKoreStart>?,
    ) {
        val plugins = pluginManager
        if (androidStart != null && kore.hostPackage != null) {
            if (mcpEnabled()) {
                guardMcpDistribution()
            }
            androidStart.configure {
                it.packageName.set(requireNotNull(applicationNamespace()))
                it.delegatePackage.set(kore.hostPackage)
            }
            return
        }
        val layer = kore.module(path).layer
        val hasApplicationPlugin = plugins.hasPlugin("application") || plugins.hasPlugin(ANDROID_APP)
        if (hasApplicationPlugin && KoreModule.infer(path).layer != null && layer != KoreLayer.App) {
            throw GradleException(
                "Kore ($path): el plugin de aplicación no coincide con la capa $layer. " +
                    "Declara kore { app() } o mueve el módulo a :apps:<nombre>.",
            )
        }
        if (plugins.hasPlugin("com.android.library") && !plugins.hasPlugin(KOTLIN_MULTIPLATFORM)) {
            throw GradleException("Kore ($path): las bibliotecas Android requieren Kotlin Multiplatform.")
        }
        if (!plugins.hasPlugin(KSP)) {
            throw GradleException(
                "Kore ($path) requiere KSP. Declara id(\"$KSP\") con una versión compatible con Kotlin " +
                    "en plugins {}, o usa apply false para dejarlo disponible en el classpath.",
            )
        }
        val configurations = when {
            androidStart != null -> Configurations("implementation", "ksp", "testImplementation")
                .also { addKoreDependency(it.processor, "kore-compiler") }
            else -> compilation ?: throw GradleException(
                "Kore ($path) requiere $KOTLIN_MULTIPLATFORM, $KOTLIN_JVM o $ANDROID_APP con Kotlin integrado.",
            )
        }
        if (layer == KoreLayer.Domain || layer == KoreLayer.Navigation) {
            addKoreDependency(configurations.runtime, "kore-annotations")
            // El código de registro que escribe KSP usa Module y el DSL de Koin.
            dependencies.add(configurations.runtime, "io.insert-koin:koin-core:${versions.getProperty("koinVersion")}")
        } else {
            addKoreDependency(configurations.runtime, "kore")
        }
        if (layer != KoreLayer.Navigation) {
            addKoreDependency(configurations.runtime, "kore-output")
        }
        addKoreDependency(configurations.runtime, "kore-sync")
        val structured = kore.hasStructuredLayer(path)
        if (kore.withCompose || (structured && (layer == KoreLayer.Ui || layer == KoreLayer.App))) {
            addKoreDependency(configurations.runtime, "kore-compose")
        }
        if (structured && (layer == KoreLayer.Ui || layer == KoreLayer.App)) {
            addKoreDependency(configurations.runtime, "kore-navigation")
        }
        if (kore.withTesting) {
            addKoreDependency(configurations.test, "kore-test")
        }
        if (kore.withNetworking) {
            addKoreDependency(configurations.runtime, "kore-networking")
        }

        val app = layer == KoreLayer.App || (layer == null && hasApplicationPlugin)
        val packageName = kore.packageName.orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: androidNamespace()?.takeIf { it.isNotBlank() }
            ?: group.toString().trim().takeIf { it.isNotEmpty() }
        if (app && packageName == null) {
            throw GradleException(
                "Kore ($path): la app necesita un paquete. Define kore { packageName.set(\"com.ejemplo.app\") }, " +
                    "el namespace de Android o el group del proyecto.",
            )
        }
        extensions.getByType(KspExtension::class.java).apply {
            arg("kore.moduleId", path)
            if (app) {
                arg("kore.app", "true")
                arg("kore.start", "false")
            } else if (layer != null) {
                arg("kore.app", "false")
            }
            arg("kore.package", packageName.orEmpty())
            arg("kore.exclude", kore.excludedIds.joinToString(","))
        }
        val mcp = mcpEnabled()
        if (mcp && androidStart == null && (app || layer == null || layer == KoreLayer.Ui)) {
            addKoreDependency(configurations.runtime, "kore-driver")
        }
        if (app) {
            val start = androidStart ?: registerKotlinStart()
            val appPackage = requireNotNull(packageName)
            start.configure { it.packageName.set(appPackage) }
            if (mcp) {
                guardMcpDistribution()
            }
            if (androidStart == null && mcp) {
                val version = versions.getProperty("koreVersion")
                val kmp = plugins.hasPlugin(KOTLIN_MULTIPLATFORM)
                start.configure {
                    it.mcp.set(true)
                    it.mcpExpect.set(kmp)
                }
                if (kmp) {
                    configureKmpMcp(appPackage, version)
                } else {
                    addMcpDependencies(configurations.runtime, version)
                    val bridge = registerMcpSource(
                        "Jvm",
                        providers.provider { appPackage },
                        version,
                        hasJvm = providers.provider { true },
                        actual = false,
                        enabled = true,
                    )
                    extensions
                        .getByType(KotlinJvmProjectExtension::class.java)
                        .sourceSets
                        .getByName("main")
                        .kotlin
                        .srcDir(bridge.flatMap { it.outputDirectory })
                    tasks.named("prepareKotlinIdeaImport").configure { it.dependsOn(bridge) }
                }
            }
            if (androidStart != null) {
                registerKoreSpecWithoutJvm()
            }
            pluginManager.withPlugin(KOTLIN_JVM) {
                registerJvmKoreSpec(appPackage)
            }
            pluginManager.withPlugin(KOTLIN_MULTIPLATFORM) {
                registerMultiplatformKoreSpec(appPackage)
            }
        } else {
            androidStart?.configure { it.enabled = false }
        }
    }

    private fun Project.registerStart(): TaskProvider<GenerateKoreStart> {
        val directory = layout.buildDirectory.dir("generated/kore/start/kotlin")
        return tasks.register("generateKoreStart", GenerateKoreStart::class.java) { task ->
            task.description = "Genera las funciones startKore de la app."
            task.outputDirectory.set(directory)
            task.mcp.convention(false)
            task.mcpExpect.convention(false)
        }
    }

    private fun Project.registerKotlinStart(): TaskProvider<GenerateKoreStart> {
        val start = registerStart()
        val sources = if (pluginManager.hasPlugin(KOTLIN_MULTIPLATFORM)) {
            extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets.getByName("commonMain")
        } else {
            extensions.getByType(KotlinJvmProjectExtension::class.java).sourceSets.getByName("main")
        }
        sources.kotlin.srcDir(start.flatMap { it.outputDirectory })

        // KGP registra la tarea de importación bajo demanda en multiplataforma.
        val name = "prepareKotlinIdeaImport"
        val prepare = if (name in tasks.names) tasks.named(name) else tasks.register(name)
        prepare.configure { it.dependsOn(start) }
        return start
    }

    private fun Project.addKoreDependency(
        configuration: String,
        artifact: String,
    ) {
        dependencies.add(configuration, "com.keltam.kore:$artifact:${versions.getProperty("koreVersion")}")
    }

    // Las APIs de AGP solo se consultan cuando su plugin está aplicado.
    private fun Project.androidNamespace(): String? = when {
        pluginManager.hasPlugin(ANDROID_APP) -> applicationNamespace()
        pluginManager.hasPlugin("com.android.library") -> libraryNamespace()
        pluginManager.hasPlugin("com.android.kotlin.multiplatform.library") -> multiplatformAndroidNamespace()
        else -> null
    }

    private data class Configurations(
        val runtime: String,
        val processor: String,
        val test: String,
    )

    internal companion object {
        const val MINIMUM_GRADLE = "9.6.0"
        const val ANDROID_APP = "com.android.application"
        const val KSP = "com.google.devtools.ksp"
        const val KOTLIN_JVM = "org.jetbrains.kotlin.jvm"
        const val KOTLIN_MULTIPLATFORM = "org.jetbrains.kotlin.multiplatform"
        const val KSP_METADATA_TASK = "kspCommonMainKotlinMetadata"
        val versions = Properties().apply {
            checkNotNull(KorePlugin::class.java.getResourceAsStream("/kore-plugin.properties")) {
                "Falta kore-plugin.properties en el classpath del plugin de Kore."
            }.use { load(it) }
        }
    }
}
