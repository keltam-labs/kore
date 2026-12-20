package tutorial.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent

@KoreScreen(
    route = RefreshRoute::class,
    deepLink = KoreScreen.NO_LINK,
)
@Composable
internal fun RefreshScreen() = Stateful<RefreshViewModel> {
    Column(
        modifier = Modifier.padding(all = 16.dp),
        verticalArrangement = Arrangement.spacedBy(space = 12.dp),
    ) {
        Button(onClick = { execUiIntent(intent = RefreshIntent.Request) }) {
            Text(text = "Recargar tareas")
        }
        Button(onClick = { execUiIntent(intent = RefreshIntent.Back) }) {
            Text(text = "Volver a tareas")
        }
    }
}
