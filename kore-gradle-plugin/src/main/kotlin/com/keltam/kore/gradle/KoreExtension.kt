package com.keltam.kore.gradle

import org.gradle.api.provider.Property
import org.gradle.api.provider.ProviderFactory
import javax.inject.Inject

abstract class KoreExtension
    @Inject
    constructor(
        private val providers: ProviderFactory,
    ) {
        /** Checks E3 in every compilation of this module. */
        var namedArguments: Boolean = true

        /** Enables Mokkery for this module's test compilations. */
        var mocks: Boolean = true

        /** Adds Kore's Kotlin format to Spotless if the project has no format of its own. */
        var formatting: Boolean = true

        abstract val packageName: Property<String>

        internal var hostPackage: String? = null
            private set

        /** Delegates Android app startup to the shared module's package. */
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

        /** Validation mode for modules with an inferred or declared layer. */
        var moduleCheck: KoreModuleCheck = KoreModuleCheck.Strict

        /** Design system validation mode for builds with a Design layer. */
        var designCheck: KoreModuleCheck = KoreModuleCheck.Strict

        /** Declares this project as a design system module. */
        fun design() = layer(KoreLayer.Design)

        private var declaredLayer: KoreLayer? = null
        private var declaredFeature: String? = null
        internal val hasDeclaredFeature: Boolean get() = declaredFeature != null
        internal val excludedIds = linkedSetOf<String>()

        /** Overrides the layer inferred from the project path unless [app] is called. */
        fun layer(layer: KoreLayer) {
            declaredLayer = layer
        }

        /**
         * Identifies the project's feature. If the path does not identify a layer, also declare [layer] or use
         * [app] for an application.
         */
        fun feature(name: String) {
            require(name.isNotBlank()) { "The Kore feature name cannot be blank." }
            declaredFeature = name.trim()
        }

        internal fun module(path: String): KoreModule {
            val inferred = inferredModule(path)
            val layer = if (isApp) KoreLayer.App else declaredLayer ?: inferred.layer
            return KoreModule(layer, declaredFeature ?: inferred.feature)
        }

        /**
         * Whether the layer comes from the path or [layer]. With only [app] on a custom path, Kore counts the
         * App layer when checking the graph but skips layer configuration.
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

        /** Adds kore-networking for HTTP calls and client registrations. */
        fun networking() {
            withNetworking = true
        }

        fun testing() {
            withTesting = true
        }
    }
