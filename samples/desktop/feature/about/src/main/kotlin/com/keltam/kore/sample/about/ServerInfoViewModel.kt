package com.keltam.kore.sample.about

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.navigation.Navigator

@KoreModel
internal class ServerInfoViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<ServerInfoUiState, ServerInfoUiIntent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { ServerInfoUiState },
) {
    @Action(ServerInfoUiIntent.Back::class)
    fun back(nav: Navigator) {
        nav.back()
    }

    @Action(
        ServerInfoUiIntent.ConfirmServerInfo::class,
        returnsResult = [AboutUiIntent.ServerInfoRead::class],
    )
    fun confirmServerInfo(nav: Navigator) {
        nav.back(result = AboutUiIntent.ServerInfoRead(message = "Server details marked as read"))
    }
}

internal data object ServerInfoUiState : UiState

internal sealed interface ServerInfoUiIntent : UiIntent {
    data object Back : ServerInfoUiIntent

    data object ConfirmServerInfo : ServerInfoUiIntent
}
