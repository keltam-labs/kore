package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi

/** Los clientes que Kore registra en una feature, para validar los registros y requisitos al compilar la app. */
@KoreInternalApi
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class HttpClientManifest(
    /** Los nombres de los clientes. El nombre vacío representa el cliente por defecto. */
    val provided: Array<String>,
    /** Los nombres pedidos por las interfaces de la feature, en el orden de [requiredBy]. El nombre vacío pide el cliente por defecto. */
    val required: Array<String> = [],
    /** Los nombres calificados de las interfaces que piden cada cliente. */
    val requiredBy: Array<String> = [],
    /** Los módulos de origen de las interfaces en [requiredBy]. */
    val requiredIn: Array<String> = [],
)
