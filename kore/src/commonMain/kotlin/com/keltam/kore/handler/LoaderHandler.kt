package com.keltam.kore.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Component-wide loading flag controlled by the view model. The UI can display it anywhere, for example in an
 * app-wide overlay.
 */
public interface LoaderHandler {
    /** Read-only flow of loading status. Update through [isLoading]. */
    public val isLoadingFlow: StateFlow<Boolean>

    /**
     * Single loading flag shared by all actions. When loads overlap, the first action to clear the flag clears it
     * for both. Track overlapping loads separately in state, for example with a `ResourceState` per section.
     */
    public var isLoading: Boolean
}

/** Default [LoaderHandler] implementation. */
private class DefaultLoaderHandler : LoaderHandler {
    private val loading = MutableStateFlow(value = false)

    override val isLoadingFlow: StateFlow<Boolean> = loading.asStateFlow()

    override var isLoading: Boolean
        get() = loading.value
        set(value) {
            loading.value = value
        }
}

/** Creates a [LoaderHandler]. */
public fun loaderHandler(): LoaderHandler = DefaultLoaderHandler()
