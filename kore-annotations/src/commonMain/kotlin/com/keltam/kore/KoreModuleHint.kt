package com.keltam.kore

/**
 * Pista que genera Kore para que otros módulos descubran este módulo. No se escribe a mano.
 *
 * [includes] reúne los ids de las dependencias directas e indirectas.
 * [featureEntry] es el nombre calificado del @KoreModule, si hay uno. [hasSpec] indica que este módulo publica su Kore spec.
 * [hasDestinations] indica que el módulo ofrece destinos o implementaciones de navegación, propios o transitivos. [destinationModules], [destinationRoutes] y
 * [destinationTypes] conservan el origen, nombre calificado y nombre serial de cada ruta.
 * [httpClients] y [httpClientsBy] conservan el nombre y el id de origen de los clientes HTTP.
 * [remoteClients] y [remoteClientsBy] emparejan cada cliente HTTP con la interfaz que lo pide.
 * [navigationKeys] reúne los nombres calificados de las claves de navegación públicas.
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
    /** Los módulos de origen de las interfaces en [remoteClientsBy]. */
    val remoteClientModules: Array<String> = [],
)
