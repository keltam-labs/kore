package com.gucodero.kore.gradle

import org.gradle.api.provider.Property

abstract class KoreExtension {
    abstract val packageName: Property<String>

    internal var isApp = false
        private set
    internal var withCompose = false
        private set
    internal var withKtorfit = false
        private set
    internal var withTesting = false
        private set
    /** Modo de validación para módulos con capa reconocida o declarada. */
    var moduleCheck: KoreModuleCheck = KoreModuleCheck.Strict

    private var declaredLayer: KoreLayer? = null
    private var declaredFeature: String? = null
    internal val excludedIds = linkedSetOf<String>()

    /** Declara la capa del proyecto y tiene precedencia sobre la inferencia por ruta. */
    fun layer(layer: KoreLayer) {
        declaredLayer = layer
    }

    /** Identifica la feature de un proyecto, incluso si usa una ruta Gradle personalizada. */
    fun feature(name: String) {
        require(name.isNotBlank()) { "El nombre de la feature de Kore no puede estar vacío." }
        declaredFeature = name.trim()
    }

    internal fun module(path: String): KoreModule {
        val inferred = KoreModule.infer(path)
        val layer = declaredLayer ?: inferred.layer?.let { if (isApp) KoreLayer.App else it }
        return KoreModule(layer, declaredFeature ?: inferred.feature)
    }

    fun app() {
        isApp = true
    }

    fun exclude(vararg ids: String) {
        excludedIds.addAll(ids)
    }

    fun compose() {
        withCompose = true
    }

    fun ktorfit() {
        withKtorfit = true
    }

    fun testing() {
        withTesting = true
    }
}
