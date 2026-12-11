package com.gucodero.kore.sample.about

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
import com.gucodero.kore.KoreScreen
import com.gucodero.kore.navigation.Guarded
import com.gucodero.kore.sample.notes.ServerAvailable
import com.gucodero.kore.sample.notes.NotesGraph
import com.gucodero.kore.ResourceState
import com.gucodero.kore.compose.OnInit
import com.gucodero.kore.compose.Stateful
import com.gucodero.kore.compose.UiSubstateIsEnabled
import com.gucodero.kore.compose.execUiIntent
import com.gucodero.kore.compose.uiState
import com.gucodero.kore.sample.notes.AboutRoute
import com.gucodero.kore.sample.notes.ServerInfoRoute

@KoreScreen(route = AboutRoute::class, deepLink = "notes/about", graph = NotesGraph::class, description = "Consulta el estado del servidor y reinicia las notas.")
@Composable
fun AboutScreen(viewModel: AboutViewModel) = Stateful(handlerFactory = { viewModel }) {
    val state by uiState()
    OnInit { execUiIntent(AboutUiIntent.Initialization) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = { execUiIntent(AboutUiIntent.Back) }) { Text("← Volver") }
        Text("Notas, un ejemplo de Kore", style = MaterialTheme.typography.headlineSmall)
        Text(
            when (val status = state.status) {
                is ResourceState.Success -> status.data
                is ResourceState.Error -> status.error
                else -> "Consultando el servidor…"
            },
        )
        state.serverInfo?.let { Text(it) }
        TextButton(onClick = { execUiIntent(AboutUiIntent.OpenServerInfo) }) { Text("Detalles del servidor") }
        Button(onClick = { execUiIntent(AboutUiIntent.ResetNotes) }) { Text("Reiniciar las notas") }
        UiSubstateIsEnabled<AboutUiSubstate.ResetDone> {
            Text("Notas reiniciadas", color = MaterialTheme.colorScheme.primary)
        }
        UiSubstateIsEnabled<AboutUiSubstate.ResetFailed> {
            Text("No se pudieron reiniciar las notas", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Guarded(ServerAvailable::class)
@KoreScreen(route = ServerInfoRoute::class, deepLink = "notes/server", graph = NotesGraph::class, description = "Explica el servidor del ejemplo de escritorio.")
@Composable
internal fun ServerInfoScreen(viewModel: AboutViewModel) = Stateful(handlerFactory = { viewModel }) {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Servidor del ejemplo", style = MaterialTheme.typography.headlineSmall)
        Text("El servidor de prueba guarda las notas en memoria y permite reiniciar la lista.")
        Button(onClick = { execUiIntent(AboutUiIntent.ConfirmServerInfo) }) { Text("Marcar como leído") }
        TextButton(onClick = { execUiIntent(AboutUiIntent.Back) }) { Text("← Volver") }
    }
}
