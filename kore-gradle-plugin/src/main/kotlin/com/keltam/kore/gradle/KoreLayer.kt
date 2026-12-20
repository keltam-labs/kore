package com.keltam.kore.gradle

/** Project layer inferred from the Gradle path. Override it with [KoreExtension.layer]. */
enum class KoreLayer {
    Domain,
    Data,
    Ui,
    Fixture,
    App,
    Core,
    Navigation,
    Design,
}

/** Validation level for module and design system checks. */
enum class KoreModuleCheck {
    /** Fails on violations. */
    Strict,

    /** Reports violations as warnings. */
    Warn,

    /** Disables validation for this project. */
    Off,
}

internal data class KoreModule(
    val layer: KoreLayer?,
    val feature: String?,
) {
    companion object {
        fun infer(path: String): KoreModule {
            val parts = path.removePrefix(":").split(':')
            if (parts.size == 3 && parts[0] == "features") {
                val layer = when (parts[2]) {
                    "domain" -> KoreLayer.Domain
                    "data" -> KoreLayer.Data
                    "ui" -> KoreLayer.Ui
                    "fixture" -> KoreLayer.Fixture
                    else -> null
                }
                return KoreModule(layer, parts[1])
            }
            val layer = if (parts.size == 2) {
                when (parts[0]) {
                    "apps" -> KoreLayer.App
                    "core" -> if (parts[1] == "design") KoreLayer.Design else KoreLayer.Core
                    "navigation" -> KoreLayer.Navigation
                    else -> null
                }
            } else {
                null
            }
            return KoreModule(layer, null)
        }
    }
}
