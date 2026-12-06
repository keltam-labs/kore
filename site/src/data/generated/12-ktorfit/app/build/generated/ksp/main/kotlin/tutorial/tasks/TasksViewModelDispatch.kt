// Generado por Kore (kore-compiler). No editar.
package tutorial.tasks

/**
 * Generado por Kore: despacha cada intent de [TasksViewModel] a su `@Action`.
 */
internal suspend fun dispatchTasksViewModelIntent(viewModel: TasksViewModel, intent: TasksIntent) {
  when (intent) {
    is TasksIntent.Add -> viewModel.add()
    is TasksIntent.AskDelete -> viewModel.askDelete(intent)
    is TasksIntent.Delete -> viewModel.delete(intent)
    is TasksIntent.Draft -> viewModel.draft(intent)
    is TasksIntent.Edit -> viewModel.edit(intent)
    is TasksIntent.Init -> viewModel.reload()
    is TasksIntent.Reload -> viewModel.reload()
    is TasksIntent.ReloadFromSignal -> viewModel.reloadFromSignal()
    is TasksIntent.Save -> viewModel.save(intent)
  }
}
