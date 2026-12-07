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
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget

// La decoración de KorePlugin debe funcionar incluso cuando AGP no está en el classpath.
internal object AndroidKoreStart {
    fun addGeneratedSources(
        project: Project,
        start: TaskProvider<GenerateKoreStart>,
        isApp: () -> Boolean,
    ) {
        project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
            if (!isApp()) return@onVariants
            val kotlin = variant.sources.kotlin ?: throw GradleException(
                "Kore (${project.path}): la app Android requiere el Kotlin integrado de AGP.",
            )
            kotlin.addGeneratedSourceDirectory(start, GenerateKoreStart::outputDirectory)

            // El IDE pide esta tarea al sincronizar las fuentes de la variante.
            val generateSources = "generate${variant.name.replaceFirstChar { it.uppercaseChar() }}Sources"
            project.tasks.matching { it.name == generateSources }.configureEach { it.dependsOn(start) }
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
