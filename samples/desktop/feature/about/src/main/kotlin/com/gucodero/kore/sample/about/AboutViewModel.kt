package com.gucodero.kore.sample.about

import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.AppSignal
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.ResourceState
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.UiSubstate
import com.gucodero.kore.errorResource
import com.gucodero.kore.loadingResource
import com.gucodero.kore.navigation.Navigator
import com.gucodero.kore.noneResource
import com.gucodero.kore.output.Output
import com.gucodero.kore.sample.network.NOTES_CHANGED
import com.gucodero.kore.sample.network.StatusRemoteDS
import com.gucodero.kore.sample.notes.ServerInfoRoute
import com.gucodero.kore.successResource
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
