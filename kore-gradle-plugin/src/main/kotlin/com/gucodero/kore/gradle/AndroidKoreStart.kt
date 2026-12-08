package com.gucodero.kore.gradle

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.Component
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget

// La decoración de KorePlugin debe funcionar incluso cuando AGP no está en el classpath.
internal object AndroidKoreStart {
    fun addGeneratedSources(
        project: Project,
        start: TaskProvider<GenerateKoreStart>,
        kore: KoreExtension,
        artifactVersion: String,
    ) {
        val hasJvm = project.objects.property(Boolean::class.java).convention(false)
        project.gradle.projectsEvaluated {
            // El módulo compartido puede terminar de configurar sus targets después del launcher.
            if (kore.hostPackage != null) {
                val sharedKotlin = project.parent?.extensions?.findByType(KotlinMultiplatformExtension::class.java)
                hasJvm.set(sharedKotlin?.targets?.any {
                    it.platformType == KotlinPlatformType.jvm && !it.isMultiplatformAndroidTarget()
                } == true)
            }
        }
        project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
            val layer = kore.module(project.path).layer
            if (layer != null && layer != KoreLayer.App && kore.hostPackage == null) return@onVariants
            val kotlin = variant.sources.kotlin ?: throw GradleException(
                "Kore (${project.path}): la app Android requiere el Kotlin integrado de AGP.",
            )
            val generated = if (variant.debuggable && variant.buildType != "release" && project.mcpEnabled()) {
                val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
                val appPackage = kore.packageName.map { it.trim() }.filter { it.isNotEmpty() }
                    .orElse(variant.namespace)
                project.addMcpDependencies("${variant.name}Implementation", artifactVersion)
                project.dependencies.add("${variant.name}Implementation", "com.gucodero.kore:kore-driver:$artifactVersion")
                val bridge = project.registerMcpSource(
                    suffix, appPackage, artifactVersion,
                    hasJvm = hasJvm,
                    actual = false, enabled = true,
                )
                kotlin.addGeneratedSourceDirectory(bridge, GenerateKoreMcp::outputDirectory)
                val manifest = project.tasks.register("generate${suffix}KoreMcpManifest", GenerateKoreMcpManifest::class.java) {
                    it.manifest.set(project.layout.buildDirectory.file("generated/kore/mcpManifest/${variant.name}/AndroidManifest.xml"))
                }
                variant.sources.manifests.addGeneratedManifestFile(manifest, GenerateKoreMcpManifest::manifest)
                project.tasks.register("generate${suffix}KoreStart", GenerateKoreStart::class.java) {
                    it.packageName.set(appPackage)
                    it.delegatePackage.set(kore.hostPackage)
                    it.mcp.set(true)
                    it.mcpExpect.set(false)
                    it.outputDirectory.set(project.layout.buildDirectory.dir("generated/kore/start/${variant.name}/kotlin"))
                }
            } else start
            kotlin.addGeneratedSourceDirectory(generated, GenerateKoreStart::outputDirectory)

            // El IDE pide esta tarea al sincronizar las fuentes de la variante.
            val generateSources = "generate${variant.name.replaceFirstChar { it.uppercaseChar() }}Sources"
            project.tasks.matching { it.name == generateSources }.configureEach { it.dependsOn(generated) }
        }
    }
}

internal object AndroidModuleClasspaths {
    fun register(project: Project, classpaths: MutableSet<String>) {
        project.pluginManager.withPlugin("com.android.application") {
            project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
                .onVariants { addClasspaths(it, classpaths) }
        }
        project.pluginManager.withPlugin("com.android.library") {
            project.extensions.getByType(LibraryAndroidComponentsExtension::class.java)
                .onVariants { addClasspaths(it, classpaths) }
        }
    }

    private fun addClasspaths(variant: Component, classpaths: MutableSet<String>) {
        classpaths.add(variant.compileConfiguration.name)
        classpaths.add(variant.runtimeConfiguration.name)
    }
}

internal fun Project.applicationNamespace(): String? =
    extensions.getByType(ApplicationExtension::class.java).namespace

internal fun Project.libraryNamespace(): String? =
    extensions.getByType(LibraryExtension::class.java).namespace

internal fun Project.multiplatformAndroidNamespace(): String? {
    val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java) as ExtensionAware
    return kotlin.extensions.getByType(KotlinMultiplatformAndroidLibraryExtension::class.java).namespace
}

internal fun KotlinTarget.isMultiplatformAndroidTarget(): Boolean =
    this is KotlinMultiplatformAndroidLibraryTarget
