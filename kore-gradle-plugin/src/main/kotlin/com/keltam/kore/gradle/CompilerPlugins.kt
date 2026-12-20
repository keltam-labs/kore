package com.keltam.kore.gradle

import dev.mokkery.gradle.ApplicationRule
import dev.mokkery.gradle.MokkeryGradleExtension
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion

internal fun Project.supportsCompilerPlugins(): Boolean = getKotlinPluginVersion().startsWith("2.5.")

internal fun Project.warnIncompatibleKotlin(
    feature: String,
    option: String,
) {
    val android = pluginManager.hasPlugin(KorePlugin.ANDROID_APP) && usesBuiltInKotlin()
    val hint = if (android) {
        val kotlin = KorePlugin.versions.getProperty("kotlinVersion")
        "Con Kotlin integrado de AGP, agrega al bloque plugins de la raíz " +
            "id(\"org.jetbrains.kotlin.jvm\") version \"$kotlin\" apply false. "
    } else {
        ""
    }
    warnOnce(
        option,
        "[Kore] $feature desactivado: requiere Kotlin 2.5.x, el proyecto usa ${getKotlinPluginVersion()}. " +
            hint + "Para silenciar el aviso usa kore { $option = false }.",
    )
}

private fun Project.warnOnce(
    option: String,
    message: String,
) {
    val extra = gradle.extensions.extraProperties
    synchronized(extra) {
        val key = "com.keltam.kore.${option}Warning"
        if (!extra.has(key)) {
            extra.set(key, true)
            logger.warn(message)
        }
    }
}

internal fun Project.configureMocks(kore: KoreExtension) {
    if (!supportsCompilerPlugins()) {
        afterEvaluate {
            if (kore.mocks) {
                warnIncompatibleKotlin("Mokkery", "mocks")
            }
        }
        return
    }
    // Kotlin registra los subplugins antes de afterEvaluate. Mokkery consulta la misma regla
    // para elegir las compilaciones y para agregar el runtime a los conjuntos de fuentes.
    pluginManager.apply("dev.mokkery")
    val mokkery = extensions.getByType(MokkeryGradleExtension::class.java)
    mokkery.rule.convention(
        providers.provider {
            if (kore.mocks) ApplicationRule.AllTests else ApplicationRule.Listed()
        },
    )
}
