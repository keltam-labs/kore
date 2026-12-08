package com.gucodero.kore.sample.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import com.gucodero.kore.KoreScreen
import com.gucodero.kore.ResourceState
import com.gucodero.kore.compose.DialogUiSubstate
import com.gucodero.kore.compose.FlexModalUiSubstate
import com.gucodero.kore.compose.OnInit
import com.gucodero.kore.compose.ScreenPreview
import com.gucodero.kore.compose.SnackbarHostUiSubstate
import com.gucodero.kore.compose.Stateful
import com.gucodero.kore.compose.UiSubstateIsEnabled
import com.gucodero.kore.compose.execUiIntent
import com.gucodero.kore.compose.isLoading
import com.gucodero.kore.compose.uiState
import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.successResource
import kotlin.time.Duration.Companion.seconds

/**
 * La pantalla de notas recibe el ViewModel de su destino; dentro están los interactores: el
 * estado, los intents, los efectos, la carga y los substates (el diálogo de borrar, el detalle, el snackbar y el aviso
 * de error de carga).
 */
@KoreScreen(route = NotesRoute::class, deepLink = "notes", graph = NotesGraph::class, description = "Consulta y edita las notas.")
@Composable
public fun NotesScreen(viewModel: NotesViewModel): Unit = NotesContent { viewModel }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesContent(viewModel: @Composable () -> NotesViewModel): Unit = Stateful(handlerFactory = viewModel) {
    val state by uiState()
    val loading by isLoading()

    OnInit { execUiIntent(NotesUiIntent.Initialization) }

    // DialogUiSubstate abre la ventana del diálogo; el fondo y la forma los pinta el contenido.
    DialogUiSubstate<NotesUiSubstate.ConfirmDelete> { confirm ->
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("¿Borrar la nota?", style = MaterialTheme.typography.headlineSmall)
                Text(confirm.note.text)
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = ::dismiss) { Text("Cancelar") }
                    TextButton(onClick = { execUiIntent(NotesUiIntent.ConfirmDelete(confirm.note)) }) { Text("Borrar") }
                }
            }
        }
    }
    // Un diálogo en una ventana ancha y un bottom sheet en una angosta: el contenido es el mismo.
    FlexModalUiSubstate<NotesUiSubstate.NoteDetail> { detail ->
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(Modifier.padding(24.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Nota ${detail.note.id}", style = MaterialTheme.typography.titleLarge)
                Text(detail.note.text, style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = ::dismiss, modifier = Modifier.align(Alignment.End)) { Text("Cerrar") }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notas") },
                actions = { TextButton(onClick = { execUiIntent(NotesUiIntent.OpenHelp) }) { Text("Ayuda") } },
            )
        },
        snackbarHost = {
            SnackbarHostUiSubstate(defaultDuration = 3.seconds) {
                SnackbarUiSubstate<NotesUiSubstate.NoteAdded> { added ->
                    Snackbar(Modifier.padding(16.dp)) { Text("Nota agregada: ${added.text}") }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
            UiSubstateIsEnabled<NotesUiSubstate.LoadFailed> { failed ->
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(failed.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = { execUiIntent(NotesUiIntent.Reload) }) { Text("Reintentar") }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = { execUiIntent(NotesUiIntent.UpdateDraft(it)) },
                    label = { Text("Nueva nota") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { execUiIntent(NotesUiIntent.Add(state.draft)) }, enabled = state.draft.isNotBlank()) { Text("Agregar") }
            }
            OutlinedTextField(
                value = state.filter,
                onValueChange = { execUiIntent(NotesUiIntent.UpdateFilter(it)) },
                label = { Text("Filtrar") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            NoteList(
                notes = state.visibleNotes,
                onOpen = { execUiIntent(NotesUiIntent.ShowDetail(it)) },
                onDelete = { execUiIntent(NotesUiIntent.RequestDelete(it)) },
            )
        }
    }
}

@Composable
private fun NoteList(notes: ResourceState<List<Note>>, onOpen: (Note) -> Unit, onDelete: (Note) -> Unit) {
    val list = when (notes) {
        is ResourceState.Success -> notes.data
        is ResourceState.LoadMore -> notes.data
        else -> return
    }
    if (list.isEmpty()) {
        Text("No hay notas", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { it.id }) { note ->
            Card(Modifier.fillMaxWidth().clickable { onOpen(note) }) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(note.text, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                    TextButton(onClick = { onDelete(note) }) { Text("Borrar") }
                }
            }
        }
        item { HorizontalDivider() }
    }
}

/** La pantalla sin ViewModel ni Koin: el estado y los intents salen de la preview. */
@Preview
@Composable
fun NotesScreenPreview() = MaterialTheme {
    ScreenPreview(
        uiState = NotesUiState(
            notes = successResource(listOf(Note(1, "Comprar pan"), Note(2, "Llamar a Ana"))),
            draft = "Regar las plantas",
        ),
        intents = {
            on<NotesUiIntent.UpdateDraft> { intent -> setUiState { copy(draft = intent.text) } }
            on<NotesUiIntent.RequestDelete> { intent -> NotesUiSubstate.ConfirmDelete(intent.note).enable() }
        },
    ) {
        NotesContent { error("La preview usa sus propios handlers") }
    }
}

@KoreScreen(route = NotesHelpRoute::class, deepLink = "notes/help", graph = NotesGraph::class)
@Composable
internal fun NotesHelpScreen(viewModel: NotesViewModel) = Stateful(handlerFactory = { viewModel }) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Ayuda de notas", style = MaterialTheme.typography.headlineSmall)
        Text("Escribe una nota y pulsa Agregar. Puedes filtrar la lista por el texto de la nota.")
        TextButton(onClick = { execUiIntent(NotesUiIntent.Back) }) { Text("← Volver") }
    }
}
