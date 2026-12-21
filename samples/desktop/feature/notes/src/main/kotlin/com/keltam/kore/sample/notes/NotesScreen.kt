package com.keltam.kore.sample.notes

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.ResourceState
import com.keltam.kore.compose.DialogUiSubstate
import com.keltam.kore.compose.FlexModalUiSubstate
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.OnUiEffect
import com.keltam.kore.compose.ScreenPreview
import com.keltam.kore.compose.SnackbarHostUiSubstate
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.UiSubstateIsEnabled
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.isLoading
import com.keltam.kore.compose.uiState
import com.keltam.kore.sample.notes.NotesUiIntent as UiIntent
import com.keltam.kore.sample.notes.NotesUiState as UiState
import com.keltam.kore.sample.notes.NotesUiSubstate as UiSubstate
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.successResource
import kotlin.time.Duration.Companion.seconds

object NotesTags {
    const val DRAFT = "notes.draft"

    const val ADD = "notes.add"

    const val HELP = "notes.help"

    const val CONFIRM = "notes.confirm"

    fun delete(id: Int) = "notes.delete.$id"

    fun title(id: Int) = "notes.title.$id"
}

/**
 * The Notes screen uses the back stack entry's ViewModel. Its interactors expose UI state, intents, effects,
 * loading status and substates for deletion, note details, the snackbar and load failures.
 */
@OptIn(ExperimentalMaterial3Api::class)
@KoreScreen(
    route = NotesRoute::class,
    graph = NotesGraph::class,
    deepLink = "notes",
)
@Composable
fun NotesScreen() = Stateful<NotesViewModel> {
    val state by uiState()
    val loading by isLoading()
    val listState = rememberLazyListState()

    OnUiEffect { effect ->
        when (effect) {
            is NotesUiEffect.ScrollToNote -> listState.requestScrollToItem(index = effect.index)
        }
    }

    OnInit {
        execUiIntent(intent = UiIntent.Initialization)
    }

    // DialogUiSubstate opens the dialog window. The content sets its background and shape.
    DialogUiSubstate<UiSubstate.ConfirmDelete> { confirm ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(all = 24.dp),
                verticalArrangement = Arrangement.spacedBy(space = 16.dp),
            ) {
                Text(
                    text = "Delete this note?",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(text = confirm.note.text)
                Row(modifier = Modifier.align(alignment = Alignment.End)) {
                    TextButton(onClick = ::dismiss) {
                        Text(text = "Cancel")
                    }
                    TextButton(
                        onClick = { execUiIntent(intent = UiIntent.ConfirmDelete(note = confirm.note)) },
                        modifier = Modifier.testTag(tag = NotesTags.CONFIRM),
                    ) {
                        Text(text = "Delete")
                    }
                }
            }
        }
    }

    // Show the same content in a dialog on wide windows and a bottom sheet on narrow ones.
    FlexModalUiSubstate<UiSubstate.NoteDetail> { detail ->
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .padding(all = 24.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(space = 16.dp),
            ) {
                Text(
                    text = "Note ${detail.note.id}",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = detail.note.text,
                    style = MaterialTheme.typography.bodyLarge,
                )
                TextButton(
                    onClick = ::dismiss,
                    modifier = Modifier.align(alignment = Alignment.End),
                ) {
                    Text(text = "Close")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(text = "Notes")
                },
                actions = {
                    TextButton(
                        onClick = { execUiIntent(intent = UiIntent.OpenHelp) },
                        modifier = Modifier.testTag(tag = NotesTags.HELP),
                    ) {
                        Text(text = "Help")
                    }
                },
            )
        },
        snackbarHost = {
            SnackbarHostUiSubstate(defaultDuration = 3.seconds) {
                SnackbarUiSubstate<UiSubstate.NoteAdded> { added ->
                    Snackbar(modifier = Modifier.padding(all = 16.dp)) {
                        Text(text = "Note added: ${added.text}")
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(paddingValues = padding)
                .fillMaxSize(),
        ) {
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Spacer(modifier = Modifier.height(height = 4.dp))
            }
            UiSubstateIsEnabled<UiSubstate.LoadFailed> { failed ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(all = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = failed.message,
                        modifier = Modifier.weight(weight = 1f),
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { execUiIntent(intent = UiIntent.Reload) }) {
                        Text(text = "Retry")
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(space = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = { execUiIntent(intent = UiIntent.UpdateDraft(text = it)) },
                    modifier = Modifier
                        .weight(weight = 1f)
                        .testTag(tag = NotesTags.DRAFT),
                    label = {
                        Text(text = "New note")
                    },
                    singleLine = true,
                )
                Button(
                    onClick = { execUiIntent(intent = UiIntent.Add(text = state.draft)) },
                    modifier = Modifier.testTag(tag = NotesTags.ADD),
                    enabled = state.draft.isNotBlank(),
                ) {
                    Text(text = "Add")
                }
            }
            OutlinedTextField(
                value = state.filter,
                onValueChange = { execUiIntent(intent = UiIntent.UpdateFilter(text = it)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                label = {
                    Text(text = "Filter")
                },
                singleLine = true,
            )
            NoteList(
                listState = listState,
                notes = state.visibleNotes,
                onOpen = { execUiIntent(intent = UiIntent.ShowDetail(note = it)) },
                onDelete = { execUiIntent(intent = UiIntent.RequestDelete(note = it)) },
            )
        }
    }
}

@Composable
private fun NoteList(
    listState: LazyListState,
    notes: ResourceState<List<Note>>,
    onOpen: (Note) -> Unit,
    onDelete: (Note) -> Unit,
) {
    val list = when (notes) {
        is ResourceState.Success -> notes.data
        is ResourceState.LoadMore -> notes.data
        else -> return
    }
    if (list.isEmpty()) {
        Text(
            text = "No notes",
            modifier = Modifier.padding(all = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(all = 16.dp),
        verticalArrangement = Arrangement.spacedBy(space = 8.dp),
    ) {
        items(
            items = list,
            key = { it.id },
        ) { note ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(note) },
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 8.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = note.text,
                        modifier = Modifier
                            .weight(weight = 1f)
                            .padding(vertical = 12.dp)
                            .testTag(tag = NotesTags.title(id = note.id)),
                    )
                    TextButton(
                        onClick = { onDelete(note) },
                        modifier = Modifier.testTag(tag = NotesTags.delete(id = note.id)),
                    ) {
                        Text(text = "Delete")
                    }
                }
            }
        }
        item {
            HorizontalDivider()
        }
    }
}

/** The preview supplies state and intents without a ViewModel or Koin. */
@Preview
@Composable
fun NotesScreenPreview() = MaterialTheme {
    ScreenPreview(
        uiState = UiState(
            notes = successResource(
                data = listOf(
                    Note(
                        id = 1,
                        text = "Buy bread",
                    ),
                    Note(
                        id = 2,
                        text = "Call Anna",
                    ),
                ),
            ),
            draft = "Water the plants",
        ),
        intents = {
            on<UiIntent.UpdateDraft> { intent ->
                setUiState { copy(draft = intent.text) }
            }
            on<UiIntent.RequestDelete> { intent ->
                UiSubstate.ConfirmDelete(note = intent.note).enable()
            }
        },
    ) {
        NotesScreen()
    }
}
