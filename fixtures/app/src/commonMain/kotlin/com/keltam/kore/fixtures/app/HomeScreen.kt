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

/** Checks that the screen for [HomeViewModel], which Kore registers in Koin, compiles on every target. */
@Composable
internal fun HomeScreen() = Stateful<HomeViewModel> {
    val state by uiState()
    val loading by isLoading()
    Column {
        Text(text = if (loading) "Loading" else "Visits: ${state.visits}")
        Text(
            text = "Visit",
            modifier = Modifier.clickable { execUiIntent(intent = HomeUiIntent.Visit) },
        )
    }
}
