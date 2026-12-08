package com.gucodero.kore.agent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import org.koin.compose.viewmodel.koinViewModel

/** Ámbito del ViewModel del chat durante el montaje de [rememberAgentChatOwner]. */
public class AgentChatOwner internal constructor() :
    ViewModelStoreOwner, SavedStateRegistryOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val lifecycle: LifecycleRegistry = LifecycleRegistry(this)

    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    override val defaultViewModelCreationExtras: CreationExtras = MutableCreationExtras().apply {
        this[SAVED_STATE_REGISTRY_OWNER_KEY] = this@AgentChatOwner
        this[VIEW_MODEL_STORE_OWNER_KEY] = this@AgentChatOwner
    }

    init {
        controller.performAttach()
        enableSavedStateHandles()
        controller.performRestore(null)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    internal fun dispose() {
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
    }
}

/**
 * Crea el ámbito del chat y limpia sus ViewModels al salir de la composición.
 * Llámala desde una composición que permanezca montada al navegar, fuera de los destinos del host.
 */
@Composable
public fun rememberAgentChatOwner(): AgentChatOwner {
    val owner = remember { AgentChatOwner() }
    DisposableEffect(owner) {
        onDispose { owner.dispose() }
    }
    return owner
}

/** Resuelve con Koin el ViewModel y su estado guardado dentro del ámbito de [owner]. */
@Composable
public fun agentChatViewModel(owner: AgentChatOwner): AgentChatViewModel =
    koinViewModel(viewModelStoreOwner = owner)
