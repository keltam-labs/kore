package com.ejemplo.chat

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.Description
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreScreen
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.uiState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("notas")
data object NotesRoute

data class NotesState(
    val count: Int = 0,
) : UiState

@Serializable
sealed interface NotesIntent : UiIntent {
    @Serializable
    @SerialName("add-note")
    @Description("Añade una nota")
    data object Add : NotesIntent

    @Serializable
    @SerialName("clear-notes")
    @Description("Limpia las notas")
    data object Clear : NotesIntent
}

fun interface BeforeAddingNote {
    suspend fun await()
}

@KoreModel
class NotesViewModel(
    handle: SavedStateHandle,
    private val beforeAdding: BeforeAddingNote?,
) : KoreViewModel<NotesState, NotesIntent, UiEffect>(handle, { NotesState() }) {
    @Action(NotesIntent.Add::class)
    suspend fun add() {
        beforeAdding?.await()
        setUiState { copy(count = count + 1) }
    }

    @Action(NotesIntent.Clear::class)
    fun clearNotes() {
        setUiState { copy(count = 0) }
    }
}

@KoreScreen(
    route = NotesRoute::class,
    deepLink = KoreScreen.NO_LINK,
)
@Composable
fun NotesScreen() = Stateful<NotesViewModel> {
    val state = uiState()
    BasicText("Notas: ${state.value.count}")
}
