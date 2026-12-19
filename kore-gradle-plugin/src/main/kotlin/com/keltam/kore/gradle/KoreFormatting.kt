package com.keltam.kore.gradle

import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.Project
import java.util.Properties

internal fun Project.configureKoreFormatting(versions: Properties) {
    // Respeta una configuración previa, incluida la de la raíz de Kore que ya abarca todos sus módulos.
    val spotless = "com.diffplug.spotless"
    if (pluginManager.hasPlugin(spotless) || rootProject.pluginManager.hasPlugin(spotless)) {
        return
    }
    pluginManager.apply(spotless)
    val format = extensions.getByType(SpotlessExtension::class.java)
    format.isEnforceCheck = false
    val rules = listOf("com.keltam.kore:kore-ktlint-rules:${versions.getProperty("koreVersion")}")
    val local = listOf(file(".editorconfig"), rootProject.file(".editorconfig")).firstOrNull { it.isFile }
    format.kotlin {
        it.target("src/**/*.kt")
        val ktlint = it.ktlint(versions.getProperty("ktlintVersion")).customRuleSets(rules)
        if (local != null) {
            ktlint.setEditorConfigPath(local)
        } else {
            ktlint.editorConfigOverride(koreKotlinSettings())
        }
    }
}

// Solo la sección común. Las excepciones de rutas como kore*/**/*.kt pertenecen al repo.
private fun koreKotlinSettings(): Map<String, String> =
    checkNotNull(KorePlugin::class.java.getResourceAsStream("/kore.editorconfig"))
        .bufferedReader()
        .useLines { lines ->
            lines
                .dropWhile { it.trim() != "[*.{kt,kts}]" }
                .drop(1)
                .takeWhile { !it.startsWith('[') }
                .filter { !it.startsWith('#') && '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        }
