// Generado por Kore (kore-compiler). No editar.
package tutorial.tasks

/**
 * Generado por Kore: despacha cada intent de [RefreshViewModel] a su `@Action`.
 */
internal suspend fun dispatchRefreshViewModelIntent(viewModel: RefreshViewModel, intent: RefreshIntent) {
  when (intent) {
    is RefreshIntent.Request -> viewModel.refresh()
  }
}
