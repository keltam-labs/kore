package com.gucodero.kore

/**
 * Pista que genera Kore para que otros módulos descubran este módulo. No se escribe a mano.
 *
 * [provided] contiene los nombres de instancia, y [requiredBy] y [required] emparejan cada API con el
 * nombre que pide. El nombre vacío representa la instancia por defecto. Los arrays de origen conservan
 * el id que declaró cada instancia o API. [includes] reúne los ids de las dependencias directas e indirectas.
 * [featureEntry] es el nombre calificado del @KoreModule, si hay uno. [hasSpec] indica que este módulo publica su Kore spec.
 * [hasDestinations] indica que el módulo ofrece destinos o implementaciones de navegación, propios o transitivos. [destinationModules], [destinationRoutes] y
 * [destinationTypes] conservan el origen, nombre calificado y nombre serial de cada ruta.
 * [httpClients] y [httpClientsBy] conservan el nombre y el id de origen de los clientes HTTP.
 * [remoteClients] y [remoteClientsBy] emparejan cada cliente HTTP con la interfaz que lo pide.
 * [navigationKeys] reúne los nombres calificados de las claves de navegación públicas.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class KoreModuleHint(
    val id: String,
    val provided: Array<String> = [],
    val requiredBy: Array<String> = [],
    val required: Array<String> = [],
    val includes: Array<String> = [],
    val providedBy: Array<String> = [],
    val requiredFrom: Array<String> = [],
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
)
