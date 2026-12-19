package com.keltam.kore.navigation

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UncaughtIntentErrors
import kotlin.reflect.KClass

private class ResultTarget : ViewModel() {
    var type: KClass<out ViewModel>? = null
    val pending = ArrayDeque<NavCommand.Back>()
}

private val resultTargetFactory = viewModelFactory { initializer { ResultTarget() } }

private class ReceiverNotCreated : RuntimeException()

private val lookupOnly = object : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(
        modelClass: KClass<T>,
        extras: CreationExtras,
    ): T = throw ReceiverNotCreated()
}

private fun NavBackStackEntry.resultTarget(): ResultTarget = ViewModelProvider.create(
    owner = this,
    factory = resultTargetFactory,
)["com.keltam.kore.navigation.ResultTarget", ResultTarget::class]

@PublishedApi
internal fun NavBackStackEntry.bindKoreResultTarget(type: KClass<out ViewModel>) {
    val target = resultTarget()
    target.type = type
    drainResults(
        target = target,
        type = type,
    )
}

internal fun NavBackStackEntry.deliverKoreResult(
    command: NavCommand.Back,
    model: KClass<*>? = null,
) {
    val target = resultTarget()
    target.pending.addLast(element = command)
    val type = target.type ?: model
    if (type != null) {
        drainResults(
            target = target,
            type = type,
        )
    }
}

/** El registro describe el mismo tipo con el que Koin accede al almacén de la entrada. */
@Suppress("UNCHECKED_CAST")
internal fun NavBackStackEntry.liveKoreViewModel(model: KClass<*>): KoreViewModel<*, *, *>? {
    if (!lifecycle.currentState.isAtLeast(state = Lifecycle.State.CREATED)) {
        return null
    }
    return try {
        ViewModelProvider.create(
            owner = this,
            factory = lookupOnly,
        )[model as KClass<out ViewModel>] as? KoreViewModel<*, *, *>
    } catch (_: ReceiverNotCreated) {
        null
    }
}

@OptIn(KoreInternalApi::class)
private fun NavBackStackEntry.drainResults(
    target: ResultTarget,
    type: KClass<*>,
) {
    if (target.pending.isEmpty()) {
        return
    }
    val receiver = liveKoreViewModel(model = type) ?: return
    while (target.pending.isNotEmpty()) {
        val command = target.pending.removeFirst()
        val result = checkNotNull(value = command.result)
        if (!receiver.enqueueKoreResult(result = result)) {
            UncaughtIntentErrors.reportNavigationError(
                error = IllegalArgumentException(
                    "${command.viewModel}.${command.action}: la entrada ${destination.route} " +
                        "no acepta el intent ${result::class}",
                ),
            )
        }
    }
}
