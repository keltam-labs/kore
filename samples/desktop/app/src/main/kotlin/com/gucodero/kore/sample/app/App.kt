package com.gucodero.kore.sample.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.gucodero.kore.compose.DialogUiSubstate
import com.gucodero.kore.compose.GlobalUiSubstate
import com.gucodero.kore.navigation.KoreNavHost
import com.gucodero.kore.sample.notes.ErrorNotice
import com.gucodero.kore.sample.notes.NotesRoute

/**
 * La raíz de la UI: el tema, los substates globales (el diálogo de [ErrorNotice], que cualquier pantalla puede
 * mostrar) y la navegación entre las pantallas.
 */
@Composable
internal fun App(navController: NavHostController = rememberNavController()) = MaterialTheme {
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
            KoreNavHost(NotesRoute, navController)
        }
    }
}
