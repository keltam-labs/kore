// Generado por Kore (kore-compiler). No editar.
package tutorial.tasks

/**
 * Generado por Kore: despacha cada intent de [TasksViewModel] a su `@Action`.
 */
internal suspend fun dispatchTasksViewModelIntent(viewModel: TasksViewModel, intent: TasksIntent) {
  when (intent) {
    is TasksIntent.Add -> viewModel.add()
    is TasksIntent.Draft -> viewModel.draft(intent)
    is TasksIntent.Init -> viewModel.initialize()
  }
}
