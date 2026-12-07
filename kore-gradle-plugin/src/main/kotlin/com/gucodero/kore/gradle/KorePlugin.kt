package com.gucodero.kore.gradle

import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.UnknownPluginException
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.util.Properties

class KorePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val kore = project.extensions.create("kore", KoreExtension::class.java)
        val plugins = project.pluginManager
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
            AndroidKoreStart.addGeneratedSources(project, start) {
                val layer = kore.module(project.path).layer
                layer == null || layer == KoreLayer.App
            }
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
                project.tasks.configureEach { task ->
                    if (task.name != KSP_METADATA_TASK &&
                        (task is KotlinCompilationTask<*> || task.name.startsWith("ksp"))
                    ) {
                        task.dependsOn(KSP_METADATA_TASK)
                    }
                }
            }
        }

        project.afterEvaluate { evaluated ->
            evaluated.configureOptions(kore, compilation, androidStart)
            evaluated.registerModuleCheck(kore, androidClasspaths)
        }
    }

    private fun Project.configureOptions(
        kore: KoreExtension,
        compilation: Configurations?,
        androidStart: TaskProvider<GenerateKoreStart>?,
    ) {
        val plugins = pluginManager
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
        val layer = kore.module(path).layer
        if (layer == KoreLayer.Domain) {
            addKoreDependency(configurations.runtime, "kore-annotations")
            // El código de registro que escribe KSP usa Module y el DSL de Koin.
            dependencies.add(configurations.runtime, "io.insert-koin:koin-core:${versions.getProperty("koinVersion")}")
        } else {
            addKoreDependency(configurations.runtime, "kore")
        }
        if (kore.withCompose || layer == KoreLayer.Ui || layer == KoreLayer.App) {
            addKoreDependency(configurations.runtime, "kore-compose")
        }
        if (kore.withTesting) addKoreDependency(configurations.test, "kore-test")
        if (kore.withKtorfit) {
            addKoreDependency(configurations.runtime, "kore-ktorfit")
            dependencies.add(
                configurations.processor,
                "de.jensklingenberg.ktorfit:ktorfit-ksp:${versions.getProperty("ktorfitVersion")}",
            )
        }

        val app = layer == KoreLayer.App || (layer == null &&
            (kore.isApp || plugins.hasPlugin("application") || plugins.hasPlugin(ANDROID_APP)))
        val packageName = kore.packageName.orNull?.trim()?.takeIf { it.isNotEmpty() }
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
        if (app) {
            val start = androidStart ?: registerKotlinStart()
            val appPackage = requireNotNull(packageName)
            start.configure { it.packageName.set(appPackage) }
        } else {
            androidStart?.configure { it.enabled = false }
        }
    }

    private fun Project.registerStart(): TaskProvider<GenerateKoreStart> {
        val directory = layout.buildDirectory.dir("generated/kore/start/kotlin")
        return tasks.register("generateKoreStart", GenerateKoreStart::class.java) { task ->
            task.description = "Genera las funciones startKore de la app."
            task.outputDirectory.set(directory)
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

    private fun Project.addKoreDependency(configuration: String, artifact: String) {
        dependencies.add(configuration, "com.gucodero.kore:$artifact:${versions.getProperty("koreVersion")}")
    }

    // Las APIs de AGP solo se consultan cuando su plugin está aplicado.
    private fun Project.androidNamespace(): String? = when {
        pluginManager.hasPlugin(ANDROID_APP) -> applicationNamespace()
        pluginManager.hasPlugin("com.android.library") -> libraryNamespace()
        pluginManager.hasPlugin("com.android.kotlin.multiplatform.library") -> multiplatformAndroidNamespace()
        else -> null
    }

    private data class Configurations(val runtime: String, val processor: String, val test: String)

    private companion object {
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
