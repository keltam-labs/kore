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
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.ResourceState
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.UiSubstateIsEnabled
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.uiState
import com.keltam.kore.navigation.Guarded
import com.keltam.kore.sample.notes.AboutRoute
import com.keltam.kore.sample.notes.NotesGraph
import com.keltam.kore.sample.notes.ServerAvailable
import com.keltam.kore.sample.notes.ServerInfoRoute

@KoreScreen(
    route = AboutRoute::class,
    deepLink = "notes/about",
    graph = NotesGraph::class,
)
@Composable
fun AboutScreen() = Stateful<AboutViewModel> {
    val state by uiState()
    OnInit { execUiIntent(intent = AboutUiIntent.Initialization) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(all = 24.dp),
        verticalArrangement = Arrangement.spacedBy(space = 16.dp),
    ) {
        TextButton(onClick = { execUiIntent(intent = AboutUiIntent.Back) }) {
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
        TextButton(onClick = { execUiIntent(intent = AboutUiIntent.OpenServerInfo) }) {
            Text(text = "Detalles del servidor")
        }
        Button(onClick = { execUiIntent(intent = AboutUiIntent.ResetNotes) }) {
            Text(text = "Reiniciar las notas")
        }
        UiSubstateIsEnabled<AboutUiSubstate.ResetDone> {
            Text(
                text = "Notas reiniciadas",
                color = MaterialTheme.colorScheme.primary,
            )
        }
        UiSubstateIsEnabled<AboutUiSubstate.ResetFailed> {
            Text(
                text = "No se pudieron reiniciar las notas",
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Guarded(key = ServerAvailable::class)
@KoreScreen(
    route = ServerInfoRoute::class,
    deepLink = "notes/server",
    graph = NotesGraph::class,
)
@Composable
internal fun ServerInfoScreen() = Stateful<ServerInfoViewModel> {
    Column(
        modifier = Modifier.padding(all = 24.dp),
        verticalArrangement = Arrangement.spacedBy(space = 16.dp),
    ) {
        Text(
            text = "Servidor del ejemplo",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(text = "El servidor de prueba guarda las notas en memoria y permite reiniciar la lista.")
        Button(onClick = { execUiIntent(intent = ServerInfoUiIntent.ConfirmServerInfo) }) {
            Text(text = "Marcar como leído")
        }
        TextButton(onClick = { execUiIntent(intent = ServerInfoUiIntent.Back) }) {
            Text(text = "← Volver")
        }
    }
}
