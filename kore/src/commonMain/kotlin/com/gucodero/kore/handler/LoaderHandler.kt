package com.gucodero.kore.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * La carga global de un componente: el ViewModel la enciende y la apaga, y la UI la muestra donde quiera (un
 * overlay común a toda la app, por ejemplo).
 */
public interface LoaderHandler {

    /** Emite si el componente está cargando. Es de solo lectura: se cambia con [isLoading]. */
    public val isLoadingFlow: StateFlow<Boolean>

    /** Si el componente está cargando. */
    public var isLoading: Boolean
}

/** La implementación por defecto de [LoaderHandler]. */
private class DefaultLoaderHandler : LoaderHandler {

    private val loading = MutableStateFlow(false)

    override val isLoadingFlow: StateFlow<Boolean> = loading.asStateFlow()

    override var isLoading: Boolean
        get() = loading.value
        set(value) {
            loading.value = value
        }
}

/** Crea un [LoaderHandler]. */
public fun loaderHandler(): LoaderHandler = DefaultLoaderHandler()
