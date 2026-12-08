package com.gucodero.kore.agent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.currentCompositeKeyHashCode
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.savedstate.SavedState
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.savedState
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Ámbito del ViewModel del chat con el registro de estado guardado de su composición. */
public class AgentChatOwner internal constructor(
    override val viewModelStore: ViewModelStore,
    restoredState: SavedState? = null,
) : ViewModelStoreOwner, SavedStateRegistryOwner, HasDefaultViewModelProviderFactory {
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
        controller.performRestore(restoredState)
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    internal fun save(): SavedState = savedState().also { controller.performSave(it) }

    internal fun dispose() {
        lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

private class AgentChatStore : ViewModel() {
    val store = ViewModelStore()

    override fun onCleared() {
        store.clear()
    }
}

private val chatStoreFactory = viewModelFactory { initializer { AgentChatStore() } }

/**
 * Conserva el ámbito del chat hasta que se limpie el [LocalViewModelStoreOwner] que lo envuelve.
 * Llámala junto al host de navegación, fuera de sus destinos.
 */
@Composable
public fun rememberAgentChatOwner(): AgentChatOwner {
    val parent = checkNotNull(LocalViewModelStoreOwner.current) { "El chat necesita un ViewModelStoreOwner" }
    val key = "com.gucodero.kore.agent.ui.AgentChatStore:${currentCompositeKeyHashCode}"
    val holder = remember(parent, key) {
        ViewModelProvider.create(parent.viewModelStore, chatStoreFactory)[key, AgentChatStore::class]
    }
    val owner = rememberSaveable(holder, saver = Saver(
        save = { it.save() },
        restore = { AgentChatOwner(holder.store, it) },
    )) {
        AgentChatOwner(holder.store)
    }
    DisposableEffect(owner) {
        onDispose { owner.dispose() }
    }
    return owner
}

/** Resuelve con Koin el ViewModel y su estado guardado dentro del ámbito de [owner]. */
@Composable
public fun agentChatViewModel(owner: AgentChatOwner): AgentChatViewModel =
    koinViewModel(viewModelStoreOwner = owner)

@Composable
internal fun agentChatViewModel(owner: AgentChatOwner, config: AgentChatConfig?): AgentChatViewModel =
    if (config == null) agentChatViewModel(owner) else koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(config) },
    )
