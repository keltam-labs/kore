package com.gucodero.kore.handler

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * La carga global de un componente: el ViewModel la enciende y la apaga, y la UI la muestra donde quiera (un
 * overlay común a toda la app, por ejemplo).
 */
public interface LoaderHandler {

    public val isLoadingFlow: MutableStateFlow<Boolean>

    /** Si el componente está cargando. */
    public var isLoading: Boolean
}

/** La implementación por defecto de [LoaderHandler]. */
public class DefaultLoaderHandler : LoaderHandler {

    override val isLoadingFlow: MutableStateFlow<Boolean> = MutableStateFlow(false)

    override var isLoading: Boolean
        get() = isLoadingFlow.value
        set(value) {
            isLoadingFlow.tryEmit(value)
        }
}

/** Crea un [LoaderHandler]. */
public fun loaderHandler(): LoaderHandler = DefaultLoaderHandler()
