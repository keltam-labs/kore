package com.keltam.kore.sample.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.navigation.Guarded
import com.keltam.kore.sample.about.ServerInfoUiIntent as UiIntent
import com.keltam.kore.sample.notes.NotesGraph
import com.keltam.kore.sample.notes.ServerAvailable
import com.keltam.kore.sample.notes.ServerInfoRoute

object ServerInfoTags {
    const val BACK = "serverinfo.back"

    const val CONFIRM = "serverinfo.confirm"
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
        Button(
            onClick = { execUiIntent(intent = UiIntent.ConfirmServerInfo) },
            modifier = Modifier.testTag(tag = ServerInfoTags.CONFIRM),
        ) {
            Text(text = "Marcar como leído")
        }
        TextButton(
            onClick = { execUiIntent(intent = UiIntent.Back) },
            modifier = Modifier.testTag(tag = ServerInfoTags.BACK),
        ) {
            Text(text = "← Volver")
        }
    }
}
