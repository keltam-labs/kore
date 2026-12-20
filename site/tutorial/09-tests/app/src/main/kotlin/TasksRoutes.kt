package tutorial.tasks

import com.keltam.kore.Description
import kotlinx.serialization.Serializable

@Serializable
@Description(value = "View and edit tasks.")
data object TasksRoute

@Serializable
@Description(value = "Request a task reload.")
data object RefreshRoute
