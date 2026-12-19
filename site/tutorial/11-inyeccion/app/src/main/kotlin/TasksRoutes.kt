package tutorial.tasks

import com.keltam.kore.Description
import kotlinx.serialization.Serializable

@Serializable
@Description(value = "Consulta y edita las tareas.")
data object TasksRoute

@Serializable
@Description(value = "Solicita una recarga de tareas.")
data object RefreshRoute
