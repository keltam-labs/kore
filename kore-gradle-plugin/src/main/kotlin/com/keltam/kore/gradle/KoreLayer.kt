package com.keltam.kore.gradle

/** Capa de un proyecto. Kore la infiere de su ruta Gradle y [KoreExtension.layer] permite corregirla. */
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

/** Nivel de las validaciones de módulos y design system. */
enum class KoreModuleCheck {
    /** Falla si hay infracciones. */
    Strict,

    /** Muestra las infracciones como advertencias. */
    Warn,

    /** Desactiva la validación para este proyecto. */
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
