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

/** Chat ViewModel scope with the saved state registry of its composition. */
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
 * Keeps the chat scope alive until the enclosing [LocalViewModelStoreOwner] is cleared.
 * Without that owner, the scope lives as long as the composition.
 * Call this alongside the navigation host, outside its destinations.
 */
@Composable
public fun rememberAgentChatOwner(): AgentChatOwner = rememberAgentChatOwner(parent = LocalViewModelStoreOwner.current)

/** Without [parent], the chat uses its own store and clears it when it leaves the composition. */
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

/** Resolves the ViewModel and its saved state through Koin in the scope of [owner]. */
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
