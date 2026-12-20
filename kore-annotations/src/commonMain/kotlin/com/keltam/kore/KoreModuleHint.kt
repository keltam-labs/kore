package com.keltam.kore

/**
 * Generated hint for module discovery. Do not write it by hand. [includes] lists direct and transitive dependency
 * IDs. [featureEntry] gives the fully qualified name of the @KoreModule, if present. [hasSpec] indicates whether
 * this module publishes its Kore spec. [hasDestinations] covers local and transitive destinations or navigation
 * implementations. [destinationModules], [destinationRoutes] and [destinationTypes] preserve each route's origin,
 * fully qualified name and serial name. [httpClients] and [httpClientsBy] preserve HTTP client names and origin IDs.
 * [remoteClients] and [remoteClientsBy] pair each HTTP client with the interface requesting it. [navigationKeys]
 * lists fully qualified names of public navigation keys.
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
@KoreInternalApi
public annotation class KoreModuleHint(
    val id: String,
    val includes: Array<String> = [],
    val featureEntry: String = "",
    val hasSpec: Boolean = false,
    val hasDestinations: Boolean = false,
    val destinationModules: Array<String> = [],
    val destinationRoutes: Array<String> = [],
    val destinationTypes: Array<String> = [],
    val navigationBindingKeys: Array<String> = [],
    val navigationImplementations: Array<String> = [],
    val navigationBindingModules: Array<String> = [],
    val requiredNavigationKeys: Array<String> = [],
    val navigationKeys: Array<String> = [],
    @property:KoreInternalApi
    val httpClients: Array<String> = [],
    @property:KoreInternalApi
    val httpClientsBy: Array<String> = [],
    @property:KoreInternalApi
    val remoteClients: Array<String> = [],
    @property:KoreInternalApi
    val remoteClientsBy: Array<String> = [],
    /** Source modules for the interfaces in [remoteClientsBy]. */
    val remoteClientModules: Array<String> = [],
)
