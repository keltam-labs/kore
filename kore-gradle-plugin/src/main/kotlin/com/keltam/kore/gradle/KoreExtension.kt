package com.keltam.kore.gradle

import org.gradle.api.provider.Property
import org.gradle.api.provider.ProviderFactory
import javax.inject.Inject

abstract class KoreExtension
    @Inject
    constructor(
        private val providers: ProviderFactory,
    ) {
        /** Comprueba E3 en todas las compilaciones de este módulo. */
        var namedArguments: Boolean = true

        /** Habilita Mokkery en las compilaciones de test del módulo. */
        var mocks: Boolean = true

        /** Agrega el formato Kotlin de Kore a Spotless si el proyecto no tiene uno propio. */
        var formatting: Boolean = true

        abstract val packageName: Property<String>

        internal var hostPackage: String? = null
            private set

        /** Delega el arranque de una app Android en el paquete de su módulo compartido. */
        fun androidHost(sharedPackage: String) {
            hostPackage = sharedPackage
        }

        internal var isApp = false
            private set
        internal var withCompose = false
            private set
        internal var withNetworking = false
            private set
        internal var withTesting = false
            private set

        /** Modo de validación para módulos con capa reconocida o declarada. */
        var moduleCheck: KoreModuleCheck = KoreModuleCheck.Strict

        /** Modo de validación del design system cuando el build tiene una capa Design. */
        var designCheck: KoreModuleCheck = KoreModuleCheck.Strict

        /** Declara este proyecto como módulo de design system. */
        fun design() = layer(KoreLayer.Design)

        private var declaredLayer: KoreLayer? = null
        private var declaredFeature: String? = null
        internal val hasDeclaredFeature: Boolean get() = declaredFeature != null
        internal val excludedIds = linkedSetOf<String>()

        /** Declara la capa del proyecto y tiene precedencia sobre la ruta, salvo si se llama a [app]. */
        fun layer(layer: KoreLayer) {
            declaredLayer = layer
        }

        /**
         * Identifica la feature de un proyecto. Si la ruta no identifica una capa, declara también
         * [layer] o usa [app] para una aplicación.
         */
        fun feature(name: String) {
            require(name.isNotBlank()) { "El nombre de la feature de Kore no puede estar vacío." }
            declaredFeature = name.trim()
        }

        internal fun module(path: String): KoreModule {
            val inferred = inferredModule(path)
            val layer = if (isApp) KoreLayer.App else declaredLayer ?: inferred.layer
            return KoreModule(layer, declaredFeature ?: inferred.feature)
        }

        /**
         * Si la capa sale de la ruta o de [layer]. Con solo [app] en una ruta propia, la capa App cuenta para el
         * chequeo del grafo, pero Kore no agrega la configuración de la capa.
         */
        internal fun hasStructuredLayer(path: String): Boolean =
            declaredLayer != null || inferredModule(path).layer != null

        private fun inferredModule(path: String): KoreModule {
            val inferred = KoreModule.infer(path)
            return if (path in providers.declaredDesignPaths()) inferred.copy(layer = KoreLayer.Design) else inferred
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

        /** Agrega kore-networking para llamadas HTTP y registros de clientes. */
        fun networking() {
            withNetworking = true
        }

        fun testing() {
            withTesting = true
        }
    }
