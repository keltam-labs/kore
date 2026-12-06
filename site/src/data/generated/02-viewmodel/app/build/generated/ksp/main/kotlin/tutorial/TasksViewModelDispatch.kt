// Generado por Kore (kore-compiler). No editar.
package tutorial

/**
 * Generado por Kore: despacha cada intent de [TasksViewModel] a su `@Action`.
 */
internal suspend fun dispatchTasksViewModelIntent(viewModel: TasksViewModel, intent: TasksIntent) {
  when (intent) {
    is TasksIntent.Init -> viewModel.initialize()
  }
}
