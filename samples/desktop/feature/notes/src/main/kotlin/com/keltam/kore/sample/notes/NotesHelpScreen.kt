package com.keltam.kore.sample.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.sample.notes.NotesHelpUiIntent as UiIntent

@KoreScreen(
    route = NotesHelpRoute::class,
    graph = NotesGraph::class,
    deepLink = "notes/help",
)
@Composable
internal fun NotesHelpScreen() = Stateful<NotesHelpViewModel> {
    Column(
        modifier = Modifier.padding(all = 24.dp),
        verticalArrangement = Arrangement.spacedBy(space = 16.dp),
    ) {
        Text(
            text = "Ayuda de notas",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(text = "Escribe una nota y pulsa Agregar. Puedes filtrar la lista por el texto de la nota.")
        TextButton(onClick = { execUiIntent(intent = UiIntent.Back) }) {
            Text(text = "← Volver")
        }
    }
}
