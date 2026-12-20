package com.keltam.kore

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.concurrent.Volatile

/**
 * Sole dispatcher source for [KoreViewModel]. `main` runs `viewModelScope` (including timed substates and
 * `singleJobHandler()`), the intent queue and each intent. Apps use [PlatformDispatchers].
 *
 * Tests can replace [KoreDispatchers.provider] before constructing the view model and restore it afterward. An
 * `UnconfinedTestDispatcher` starts each intent inside `execUiIntent` without advancing time. A dedicated
 * `StandardTestDispatcher` sharing the `TestCoroutineScheduler` with `runTest` lets tests inspect work on `main` and
 * advance it with `runCurrent()`.
 *
 * Only code launching directly on `Dispatchers.Main` needs `Dispatchers.setMain` with this setup. `runKoreTest` in
 * kore-test installs and restores a test provider. See `doc/testear.md`. JS lacks `Dispatchers.IO`, so the provider
 * omits `io`.
 */
public interface DispatcherProvider {
    /** Dispatcher for `viewModelScope`, the intent queue and each intent. */
    public val main: CoroutineDispatcher
}

/**
 * Platform dispatchers. `main` uses `Dispatchers.Main.immediate` where supported and `Dispatchers.Main` elsewhere.
 * Lookup at use time respects `Dispatchers.setMain`. On desktop, Kore includes `kotlinx-coroutines-swing` at runtime
 * so `Dispatchers.Main` uses the same Swing event thread as Compose Desktop.
 */
public object PlatformDispatchers : DispatcherProvider {
    override val main: CoroutineDispatcher
        get() = try {
            Dispatchers.Main.immediate
        } catch (_: UnsupportedOperationException) {
            Dispatchers.Main
        }
}

/**
 * Each view model reads its [DispatcherProvider] once at construction and keeps it for life. Apps leave it
 * unchanged. Tests replace it temporarily and restore it afterward.
 */
public object KoreDispatchers {
    /**
     * Current provider, defaulting to [PlatformDispatchers]. `KoreViewModel` and `uiIntentHandler` read it at
     * construction. Tests and `runKoreTest` may replace it. `@Volatile` makes changes visible to view models
     * constructed on other threads.
     */
    @Volatile
    public var provider: DispatcherProvider = PlatformDispatchers
}
