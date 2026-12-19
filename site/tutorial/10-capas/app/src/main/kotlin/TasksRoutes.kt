package tutorial.tasks

import com.keltam.kore.Description
import kotlinx.serialization.Serializable

@Serializable
@Description("Consulta y edita las tareas.")
data object TasksRoute

@Serializable
@Description("Solicita una recarga de tareas.")
data object RefreshRoute
