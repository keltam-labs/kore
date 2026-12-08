package com.ejemplo.chat

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.SavedStateHandle
import com.gucodero.kore.Action
import com.gucodero.kore.Description
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreScreen
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("notas")
data object NotesRoute

data class NotesState(val count: Int = 0) : UiState

@Serializable
sealed interface NotesIntent : UiIntent {
    @Serializable
    @SerialName("add-note")
    @Description("Añade una nota")
    data object Add : NotesIntent

    @Serializable
    @SerialName("clear-notes")
    data object Clear : NotesIntent
}

fun interface BeforeAddingNote {
    suspend fun await()
}

@KoreModel
class NotesViewModel(handle: SavedStateHandle, private val beforeAdding: BeforeAddingNote?) :
    KoreViewModel<NotesState, NotesIntent, UiEffect>(handle, { NotesState() }) {
    @Action(NotesIntent.Add::class, description = "Descripción de la acción")
    suspend fun add() {
        beforeAdding?.await()
        setUiState { copy(count = count + 1) }
    }

    @Action(NotesIntent.Clear::class, description = "Limpia las notas")
    fun clearNotes() {
        setUiState { copy(count = 0) }
    }
}

@KoreScreen(route = NotesRoute::class, deepLink = KoreScreen.NO_LINK)
@Composable
fun NotesScreen(viewModel: NotesViewModel) {
    val state = viewModel.uiStateFlow.collectAsState()
    BasicText("Notas: ${state.value.count}")
}
