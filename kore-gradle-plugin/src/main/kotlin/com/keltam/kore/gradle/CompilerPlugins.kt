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
        "With AGP's built-in Kotlin, add the following to the root plugins block: " +
            "id(\"org.jetbrains.kotlin.jvm\") version \"$kotlin\" apply false. "
    } else {
        ""
    }
    warnOnce(
        option,
        "[Kore] $feature disabled: requires Kotlin 2.5.x, but the project uses ${getKotlinPluginVersion()}. " +
            hint + "To silence this warning, use kore { $option = false }.",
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
    // Kotlin registers subplugins before afterEvaluate. Mokkery uses the same rule to select compilations and
    // add the runtime to source sets.
    pluginManager.apply("dev.mokkery")
    val mokkery = extensions.getByType(MokkeryGradleExtension::class.java)
    mokkery.rule.convention(
        providers.provider {
            if (kore.mocks) ApplicationRule.AllTests else ApplicationRule.Listed()
        },
    )
}
