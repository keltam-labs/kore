package com.keltam.kore.fixtures.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.isLoading
import com.keltam.kore.compose.uiState

/** La pantalla de [HomeViewModel], que Kore registra en Koin: comprueba que compila en cada target. */
@Composable
internal fun HomeScreen() = Stateful<HomeViewModel> {
    val state by uiState()
    val loading by isLoading()
    Column {
        Text(text = if (loading) "Cargando" else "Visitas: ${state.visits}")
        Text(
            text = "Visitar",
            modifier = Modifier.clickable { execUiIntent(intent = HomeUiIntent.Visit) },
        )
    }
}
