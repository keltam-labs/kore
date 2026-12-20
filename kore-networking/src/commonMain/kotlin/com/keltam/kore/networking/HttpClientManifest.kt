package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi

/**
 * HTTP clients registered in a feature module for compile-time validation of app registrations and requirements.
 */
@KoreInternalApi
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class HttpClientManifest(
    /** Client names. An empty name denotes the default client. */
    val provided: Array<String>,
    /**
     * Client names requested by feature interfaces in [requiredBy] order. An empty name requests the default client.
     */
    val required: Array<String> = [],
    /** Fully qualified names of the interfaces requesting each client. */
    val requiredBy: Array<String> = [],
    /** Source modules of the interfaces in [requiredBy]. */
    val requiredIn: Array<String> = [],
)
