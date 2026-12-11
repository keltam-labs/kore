package com.gucodero.kore.networking

import com.gucodero.kore.KoreInternalApi

/** Los clientes que Kore registra en una feature, para validar los duplicados al compilar la app. */
@KoreInternalApi
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class HttpClientManifest(
    /** Los nombres de los clientes. El nombre vacío representa el cliente por defecto. */
    val provided: Array<String>,
)
