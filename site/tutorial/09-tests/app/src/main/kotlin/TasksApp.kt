package tutorial.tasks

import androidx.compose.runtime.Composable
import com.keltam.kore.navigation.KoreNavHost

@Composable
fun TasksApp() {
    KoreNavHost(start = TasksRoute)
}
