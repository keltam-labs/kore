package com.gucodero.kore

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Los dispatchers de [KoreViewModel]: es la única fuente de la que el ViewModel toma dónde corre. `main` es el del
 * `viewModelScope` (y con él, el de los substates temporizados y `singleJobHandler()`) y el de cada intent; `default`,
 * donde el handler lee la cola de intents. En la app son los de la plataforma ([PlatformDispatchers]).
 *
 * En un test basta con instalar un proveedor de dispatchers de test en [KoreDispatchers.provider] antes de construir
 * el ViewModel y restaurar el anterior al terminar. Con un mismo `UnconfinedTestDispatcher` en `main` y en `default`,
 * cada intent empieza a correr dentro de `execUiIntent`, sin avanzar el reloj; con dos `StandardTestDispatcher`
 * distintos del mismo `TestCoroutineScheduler`, el test ve en cuál corre cada cosa y la avanza con `runCurrent()`.
 * Con ese proveedor instalado Kore no toca `Dispatchers.Main`, así que no hace falta `Dispatchers.setMain`; solo lo
 * necesita el código propio que lance en `Dispatchers.Main` directamente. `runKoreTest`, de kore-test, instala y
 * restaura un proveedor así; la guía está en `doc/testear.md`.
 *
 * No tiene `io`: `Dispatchers.IO` no existe en JS.
 */
public interface DispatcherProvider {
    /** Donde corren el `viewModelScope` y cada intent. */
    public val main: CoroutineDispatcher

    /** Donde el handler lee la cola de intents. */
    public val default: CoroutineDispatcher
}

/**
 * Los dispatchers de la plataforma: `main` es `Dispatchers.Main.immediate`, o `Dispatchers.Main` donde la plataforma
 * no tiene despacho inmediato. Se leen al usarse, no al crearse, así que siguen a `Dispatchers.setMain`.
 *
 * En escritorio, Kore trae `kotlinx-coroutines-swing` en tiempo de ejecución: `Dispatchers.Main` es el hilo de eventos
 * de Swing, el mismo de Compose Desktop.
 */
public object PlatformDispatchers : DispatcherProvider {
    override val main: CoroutineDispatcher
        get() = try {
            Dispatchers.Main.immediate
        } catch (_: UnsupportedOperationException) {
            Dispatchers.Main
        }
    override val default: CoroutineDispatcher get() = Dispatchers.Default
}

/**
 * El [DispatcherProvider] que toma cada ViewModel al construirse; lo lee una vez y lo usa toda su vida. En la app
 * nunca cambia; un test lo cambia mientras dura y lo restaura al terminar.
 */
public object KoreDispatchers {
    /**
     * El proveedor actual; por defecto, [PlatformDispatchers]. Lo leen `KoreViewModel` y `uiIntentHandler` al
     * crearse; lo cambian `runKoreTest` de kore-test y los tests que instalan su propio proveedor.
     */
    public var provider: DispatcherProvider = PlatformDispatchers
}
