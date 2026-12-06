package com.gucodero.kore.sample.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gucodero.kore.Kore
import com.gucodero.kore.compose.DialogUiSubstate
import com.gucodero.kore.compose.GlobalUiSubstate
import com.gucodero.kore.sample.notes.ErrorNotice
import com.gucodero.kore.sample.notes.NotesKore
import com.gucodero.kore.sample.notes.NotesScreen
import io.ktor.client.HttpClient
import org.koin.dsl.module

/** El punto de entrada de Kore en la app: `AppKore().koinModules` trae el suyo y el de [NotesKore]. */
@Kore(modules = [NotesKore::class])
internal class AppKore

/** Lo que la app declara a mano en Koin: el servidor de mentira y el `HttpClient` que piden las instancias de Ktorfit. */
internal fun appModule(server: FakeServer) = module {
    single { HttpClient(server.engine) { expectSuccess = true } }
}

private enum class Screen { Notes, About }

/**
 * La raíz de la UI: el tema, los substates globales (el diálogo de [ErrorNotice], que cualquier pantalla puede
 * mostrar) y la navegación, que sigue los efectos de cada pantalla.
 */
@Composable
internal fun App() = MaterialTheme {
    var screen by remember { mutableStateOf(Screen.Notes) }
    GlobalUiSubstate(
        substates = {
            DialogUiSubstate<ErrorNotice> { notice ->
                Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("No se pudo", style = MaterialTheme.typography.headlineSmall)
                        Text(notice.message)
                        TextButton(onClick = ::dismiss, modifier = Modifier.align(Alignment.End)) { Text("Entendido") }
                    }
                }
            }
        },
    ) {
        Surface {
            when (screen) {
                Screen.Notes -> NotesScreen(onOpenAbout = { screen = Screen.About })
                Screen.About -> AboutScreen(onBack = { screen = Screen.Notes })
            }
        }
    }
}
