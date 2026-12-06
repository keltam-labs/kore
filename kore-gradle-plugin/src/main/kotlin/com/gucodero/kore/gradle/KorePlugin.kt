package com.gucodero.kore.gradle

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import com.android.build.api.dsl.LibraryExtension
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.plugins.UnknownPluginException
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.util.Properties

class KorePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val kore = project.extensions.create("kore", KoreExtension::class.java)
        val plugins = project.pluginManager

        if (!plugins.hasPlugin(KSP)) {
            try {
                plugins.apply(KSP)
            } catch (_: UnknownPluginException) {
                // Todavía puede aplicarlo otro plugin antes de que termine la configuración.
            }
        }

        var compilation: Configurations? = null
        plugins.withPlugin(KSP) {
            plugins.withPlugin(KOTLIN_JVM) {
                compilation = Configurations("implementation", "ksp", "testImplementation")
                    .also { project.addCoreDependencies(it) }
            }
            plugins.withPlugin(KOTLIN_MULTIPLATFORM) {
                val sourceSets = project.extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets
                val commonMain = sourceSets.getByName("commonMain")
                commonMain.kotlin.srcDir(project.layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin"))
                compilation = Configurations(
                    commonMain.implementationConfigurationName,
                    "kspCommonMainMetadata",
                    sourceSets.getByName("commonTest").implementationConfigurationName,
                ).also { project.addCoreDependencies(it) }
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
            evaluated.configureOptions(kore, compilation)
        }
    }

    private fun Project.configureOptions(kore: KoreExtension, compilation: Configurations?) {
        val plugins = pluginManager
        val isKmp = plugins.hasPlugin(KOTLIN_MULTIPLATFORM)
        val isAndroid = plugins.hasPlugin("com.android.application") || plugins.hasPlugin("com.android.library")
        if (!isKmp && isAndroid) {
            throw GradleException("Kore ($path): Android sin Kotlin Multiplatform queda fuera de esta versión del plugin.")
        }
        if (!plugins.hasPlugin(KSP)) {
            throw GradleException(
                "Kore ($path) requiere KSP. Declara id(\"$KSP\") con una versión compatible con Kotlin " +
                    "en plugins {}, o usa apply false para dejarlo disponible en el classpath.",
            )
        }
        val configurations = compilation ?: throw GradleException(
            "Kore ($path) requiere $KOTLIN_MULTIPLATFORM o $KOTLIN_JVM.",
        )
        if (kore.withCompose) addKoreDependency(configurations.runtime, "kore-compose")
        if (kore.withTesting) addKoreDependency(configurations.test, "kore-test")
        if (kore.withKtorfit) {
            addKoreDependency(configurations.runtime, "kore-ktorfit")
            dependencies.add(
                configurations.processor,
                "de.jensklingenberg.ktorfit:ktorfit-ksp:${versions.getProperty("ktorfitVersion")}",
            )
        }

        val app = kore.isApp || plugins.hasPlugin("application") || plugins.hasPlugin("com.android.application")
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
            if (app) arg("kore.app", "true")
            arg("kore.package", packageName.orEmpty())
            arg("kore.exclude", kore.excludedIds.joinToString(","))
        }
    }

    private fun Project.addCoreDependencies(configurations: Configurations) {
        addKoreDependency(configurations.runtime, "kore")
        addKoreDependency(configurations.processor, "kore-compiler")
    }

    private fun Project.addKoreDependency(configuration: String, artifact: String) {
        dependencies.add(configuration, "com.gucodero.kore:$artifact:${versions.getProperty("koreVersion")}")
    }

    // Las APIs de AGP solo se consultan cuando su plugin está aplicado.
    private fun Project.androidNamespace(): String? = when {
        pluginManager.hasPlugin("com.android.application") -> applicationNamespace()
        pluginManager.hasPlugin("com.android.library") -> libraryNamespace()
        pluginManager.hasPlugin("com.android.kotlin.multiplatform.library") -> multiplatformAndroidNamespace()
        else -> null
    }

    private fun Project.applicationNamespace(): String? = extensions.getByType(ApplicationExtension::class.java).namespace

    private fun Project.libraryNamespace(): String? = extensions.getByType(LibraryExtension::class.java).namespace

    private fun Project.multiplatformAndroidNamespace(): String? {
        val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java) as ExtensionAware
        return kotlin.extensions.getByType(KotlinMultiplatformAndroidLibraryExtension::class.java).namespace
    }

    private data class Configurations(val runtime: String, val processor: String, val test: String)

    private companion object {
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
