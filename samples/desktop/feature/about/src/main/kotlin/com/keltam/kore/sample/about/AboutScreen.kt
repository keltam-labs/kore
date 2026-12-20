package com.keltam.kore.sample.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.ResourceState
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.UiSubstateIsEnabled
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.uiState
import com.keltam.kore.sample.about.AboutUiIntent as UiIntent
import com.keltam.kore.sample.about.AboutUiSubstate as UiSubstate
import com.keltam.kore.sample.notes.AboutRoute
import com.keltam.kore.sample.notes.NotesGraph

object AboutTags {
    const val BACK = "about.back"

    const val DETAILS = "about.details"

    const val RESET = "about.reset"
}

@KoreScreen(
    route = AboutRoute::class,
    deepLink = "notes/about",
    graph = NotesGraph::class,
)
@Composable
fun AboutScreen() = Stateful<AboutViewModel> {
    val state by uiState()
    OnInit { execUiIntent(intent = UiIntent.Initialization) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(all = 24.dp),
        verticalArrangement = Arrangement.spacedBy(space = 16.dp),
    ) {
        TextButton(
            onClick = { execUiIntent(intent = UiIntent.Back) },
            modifier = Modifier.testTag(tag = AboutTags.BACK),
        ) {
            Text(text = "← Volver")
        }
        Text(
            text = "Notas, un ejemplo de Kore",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = when (val status = state.status) {
                is ResourceState.Success -> status.data
                is ResourceState.Error -> status.error
                else -> "Consultando el servidor…"
            },
        )
        state.serverInfo?.let {
            Text(text = it)
        }
        TextButton(
            onClick = { execUiIntent(intent = UiIntent.OpenServerInfo) },
            modifier = Modifier.testTag(tag = AboutTags.DETAILS),
        ) {
            Text(text = "Detalles del servidor")
        }
        Button(
            onClick = { execUiIntent(intent = UiIntent.ResetNotes) },
            modifier = Modifier.testTag(tag = AboutTags.RESET),
        ) {
            Text(text = "Reiniciar las notas")
        }
        UiSubstateIsEnabled<UiSubstate.ResetDone> {
            Text(
                text = "Notas reiniciadas",
                color = MaterialTheme.colorScheme.primary,
            )
        }
        UiSubstateIsEnabled<UiSubstate.ResetFailed> {
            Text(
                text = "No se pudieron reiniciar las notas",
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
