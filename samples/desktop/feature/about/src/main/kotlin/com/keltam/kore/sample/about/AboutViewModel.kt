package com.keltam.kore.sample.about

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.AppSignal
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.ResourceState
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UiSubstate
import com.keltam.kore.errorResource
import com.keltam.kore.loadingResource
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.noneResource
import com.keltam.kore.output.Output
import com.keltam.kore.sample.network.NOTES_CHANGED
import com.keltam.kore.sample.network.StatusRemoteDS
import com.keltam.kore.sample.notes.ServerInfoRoute
import com.keltam.kore.successResource
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Consulta el estado del servidor y permite reiniciar las notas. */
@KoreModel
class AboutViewModel(
    savedStateHandle: SavedStateHandle,
    private val status: StatusRemoteDS,
) : KoreViewModel<AboutUiState, AboutUiIntent, UiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { AboutUiState() },
) {
    @Action(AboutUiIntent.Initialization::class)
    suspend fun load() {
        setUiState { copy(status = loadingResource()) }
        val result = status.status()
        setUiState {
            copy(status = when (result) {
                is Output.Success -> successResource(result.data)
                is Output.Failure -> errorResource(error = "No se pudo consultar el servidor")
            })
        }
    }

    @Action(AboutUiIntent.Back::class)
    fun back(navigator: Navigator) {
        navigator.back()
    }

    @Action(AboutUiIntent.OpenServerInfo::class, navigatesTo = [ServerInfoRoute::class])
    fun openServerInfo(nav: Navigator) {
        nav.navigate(ServerInfoRoute)
    }

    @Action(AboutUiIntent.ConfirmServerInfo::class, returnsResult = [AboutUiIntent.ServerInfoRead::class])
    fun confirmServerInfo(nav: Navigator) {
        nav.back(result = AboutUiIntent.ServerInfoRead("Detalles del servidor leídos"))
    }

    @Action(AboutUiIntent.ServerInfoRead::class)
    fun showServerInfoResult(intent: AboutUiIntent.ServerInfoRead) {
        setUiState { copy(serverInfo = intent.message) }
    }

    private var resetJob: Job? = null

    @Action(AboutUiIntent.ResetNotes::class)
    fun resetNotes() {
        if (resetJob?.isActive == true) return
        resetJob = viewModelScope.launch {
            // El usuario puede volver mientras termina el reinicio. Notas recibe la señal incluso al cerrar esta entrada.
            val result = withContext(NonCancellable) {
                status.reset().also {
                    if (it is Output.Success) AppSignal.send(NOTES_CHANGED)
                }
            }
            when (result) {
                is Output.Success -> AboutUiSubstate.ResetDone.enable(duration = 2.seconds)
                is Output.Failure -> {
                    AboutUiSubstate.ResetFailed.enable(duration = 2.seconds)
                    return@launch
                }
            }
            AboutUiIntent.Initialization.exec()
        }
    }
}

data class AboutUiState(
    val status: ResourceState<String> = noneResource(),
    val serverInfo: String? = null,
) : UiState

sealed interface AboutUiIntent : UiIntent {
    data object Initialization : AboutUiIntent
    data object ResetNotes : AboutUiIntent
    data object Back : AboutUiIntent
    data object OpenServerInfo : AboutUiIntent
    data object ConfirmServerInfo : AboutUiIntent
    data class ServerInfoRead(val message: String) : AboutUiIntent
}

internal sealed interface AboutUiSubstate : UiSubstate {
    data object ResetDone : AboutUiSubstate
    data object ResetFailed : AboutUiSubstate
}
