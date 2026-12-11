// Generado por Kore (kore-compiler). No editar.
@file:Suppress("DEPRECATION", "DEPRECATION_ERROR", "OVERRIDE_DEPRECATION")

package tutorial.tasks

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.sync.CallQueues
import kotlin.Int
import kotlin.OptIn
import kotlin.String
import kotlin.Suppress
import kotlin.Unit
import kotlin.collections.List

@OptIn(KoreInternalApi::class)
internal class TasksRepositoryQueued(
  private val impl_: TasksRepository,
  private val queues: CallQueues,
) : TasksRepository by impl_ {
  override suspend fun reload(): NetworkOutput<List<Task>> = this.queues.run(KEY_1) { this.impl_.reload() }

  override suspend fun add(title: String): NetworkOutput<Task> = this.queues.run(KEY_2) { this.impl_.add(title) }

  override suspend fun edit(id: Int, title: String): NetworkOutput<Task> = this.queues.run(KEY_3) { this.impl_.edit(id, title) }

  override suspend fun delete(id: Int): NetworkOutput<Unit> = this.queues.run(KEY_4) { this.impl_.delete(id) }

  private companion object {
    public const val KEY_1: String = "tutorial.tasks.TasksRepository#reload()"

    public const val KEY_2: String = "tutorial.tasks.TasksRepository#add(kotlin.String)"

    public const val KEY_3: String = "tutorial.tasks.TasksRepository#edit(kotlin.Int,kotlin.String)"

    public const val KEY_4: String = "tutorial.tasks.TasksRepository#delete(kotlin.Int)"
  }
}
