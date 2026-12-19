package com.keltam.kore.handler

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

    /**
     * Si el componente está cargando. Es un único indicador, no un contador: si dos acciones cargan a la vez, la
     * primera que lo apaga lo apaga para las dos. Con cargas que se solapan conviene llevar cada carga en el estado
     * (por ejemplo, un `ResourceState` por sección).
     */
    public var isLoading: Boolean
}

/** La implementación por defecto de [LoaderHandler]. */
private class DefaultLoaderHandler : LoaderHandler {
    private val loading = MutableStateFlow(value = false)

    override val isLoadingFlow: StateFlow<Boolean> = loading.asStateFlow()

    override var isLoading: Boolean
        get() = loading.value
        set(value) {
            loading.value = value
        }
}

/** Crea un [LoaderHandler]. */
public fun loaderHandler(): LoaderHandler = DefaultLoaderHandler()
