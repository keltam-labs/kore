package com.keltam.kore.gradle

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.ProviderFactory

internal fun Project.configureDesignCheck(
    kore: KoreExtension,
    configureAndroidHost: () -> Unit,
) {
    gradle.projectsEvaluated {
        val androidHost = kore.hostPackage != null && pluginManager.hasPlugin("com.android.application")
        val declaredDesign = declaredDesignPaths()
        val hasDesign = rootProject.allprojects.any { candidate ->
            val metadata = candidate.extensions.extraProperties
            if (metadata.has(MODULE_LAYER)) {
                metadata.get(MODULE_LAYER) == KoreLayer.Design.name
            } else {
                candidate.path == ":core:design" || candidate.path in declaredDesign
            }
        }
        if (!pluginManager.hasPlugin("com.google.devtools.ksp")) {
            if (hasDesign && androidHost) {
                val message = "Kore ($path): el design system requiere KSP. Declara el plugin com.google.devtools.ksp."
                when (kore.designCheck) {
                    KoreModuleCheck.Strict -> throw GradleException(message)
                    KoreModuleCheck.Warn -> logger.warn(message)
                    KoreModuleCheck.Off -> Unit
                }
            }
            return@projectsEvaluated
        }
        val ksp = extensions.getByType(KspExtension::class.java)
        val layer = if (androidHost || ksp.arguments["kore.app"] == "true") KoreLayer.App else kore.module(path).layer
        layer?.let { ksp.arg("kore.layer", it.name.lowercase()) }
        ksp.arg("kore.designCheck", kore.designCheck.name.lowercase())

        if (!hasDesign) {
            return@projectsEvaluated
        }
        ksp.arg("kore.design", "true")
        if (kore.designCheck == KoreModuleCheck.Off || layer !in checkedLayers) {
            return@projectsEvaluated
        }
        if (androidHost) {
            configureAndroidHost()
            ksp.arg("kore.designOnly", "true")
        }
        ksp.arg(
            "kore.buildDir",
            layout.buildDirectory
                .get()
                .asFile.absolutePath,
        )

        // KSP incremental puede entregar solo archivos sucios. Estas reglas también necesitan
        // las declaraciones vecinas y los imports de archivos que KSP podría considerar limpios.
        tasks.withType(KspAATask::class.java).configureEach { task ->
            task.kspConfig.incremental.set(false)
        }
    }
}

private val checkedLayers = setOf(KoreLayer.Ui, KoreLayer.App, KoreLayer.Design)

internal fun Project.declaredDesignPaths(): Set<String> = providers.declaredDesignPaths()

internal fun ProviderFactory.declaredDesignPaths(): Set<String> = gradleProperty("kore.designModules")
    .orNull
    .orEmpty()
    .split(',')
    .map(String::trim)
    .filter { it.startsWith(':') }
    .toSet()
