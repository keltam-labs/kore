package com.gucodero.kore

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Los dispatchers con los que [KoreViewModel] y su handler de intents lanzan su trabajo. En la app son los de la
 * plataforma ([PlatformDispatchers]); un test instala los suyos en [KoreDispatchers.provider] para que el ViewModel
 * corra en un solo hilo, como en la app.
 *
 * No tiene `io`: `Dispatchers.IO` no existe en JS.
 */
public interface DispatcherProvider {
    /** Donde corre cada intent. */
    public val main: CoroutineDispatcher

    /** Donde el handler lee la cola de intents. */
    public val default: CoroutineDispatcher
}

/** Los dispatchers de la plataforma. Se leen al usarse, no al crearse: los tests cambian `Main`. */
public object PlatformDispatchers : DispatcherProvider {
    override val main: CoroutineDispatcher get() = Dispatchers.Main
    override val default: CoroutineDispatcher get() = Dispatchers.Default
}

/**
 * El [DispatcherProvider] que toma cada ViewModel al construirse. En la app nunca cambia; un test lo cambia mientras
 * dura y lo restaura al terminar.
 */
public object KoreDispatchers {
    public var provider: DispatcherProvider = PlatformDispatchers
}
