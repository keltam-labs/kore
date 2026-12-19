package com.keltam.kore.agent.ui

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
) : ViewModelStoreOwner,
    SavedStateRegistryOwner,
    HasDefaultViewModelProviderFactory {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry(provider = this)

        private val controller = SavedStateRegistryController.create(owner = this)
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        override val defaultViewModelCreationExtras: CreationExtras = MutableCreationExtras().apply {
            this[SAVED_STATE_REGISTRY_OWNER_KEY] = this@AgentChatOwner
            this[VIEW_MODEL_STORE_OWNER_KEY] = this@AgentChatOwner
        }

        init {
            controller.performAttach()
            enableSavedStateHandles()
            controller.performRestore(savedState = restoredState)
            lifecycle.handleLifecycleEvent(event = Lifecycle.Event.ON_CREATE)
        }

        internal fun save(): SavedState = savedState().also { controller.performSave(outBundle = it) }

        internal fun dispose() {
            lifecycle.handleLifecycleEvent(event = Lifecycle.Event.ON_DESTROY)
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
 * Si falta ese dueño, el ámbito vive con la composición.
 * Llámala junto al host de navegación, fuera de sus destinos.
 */
@Composable
public fun rememberAgentChatOwner(): AgentChatOwner = rememberAgentChatOwner(parent = LocalViewModelStoreOwner.current)

/** Sin [parent], el chat usa su propio almacén y lo limpia al salir de la composición. */
@Composable
internal fun rememberAgentChatOwner(parent: ViewModelStoreOwner?): AgentChatOwner {
    val key = "com.keltam.kore.agent.ui.AgentChatStore:$currentCompositeKeyHashCode"
    val store = remember(
        key1 = parent,
        key2 = key,
    ) {
        if (parent == null) {
            ViewModelStore()
        } else {
            ViewModelProvider
                .create(
                    store = parent.viewModelStore,
                    factory = chatStoreFactory,
                )[key, AgentChatStore::class]
                .store
        }
    }
    val owner = rememberSaveable(
        store,
        saver = Saver(
            save = { it.save() },
            restore = {
                AgentChatOwner(
                    viewModelStore = store,
                    restoredState = it,
                )
            },
        ),
    ) {
        AgentChatOwner(viewModelStore = store)
    }
    DisposableEffect(
        key1 = owner,
        key2 = parent,
    ) {
        onDispose {
            owner.dispose()
            if (parent == null) {
                store.clear()
            }
        }
    }
    return owner
}

/** Resuelve con Koin el ViewModel y su estado guardado dentro del ámbito de [owner]. */
@Composable
public fun agentChatViewModel(owner: AgentChatOwner): AgentChatViewModel = koinViewModel(viewModelStoreOwner = owner)

@Composable
internal fun agentChatViewModel(
    owner: AgentChatOwner,
    config: AgentChatConfig?,
): AgentChatViewModel = if (config == null) {
    agentChatViewModel(owner = owner)
} else {
    koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(config) },
    )
}
