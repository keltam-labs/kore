// Generado por Kore (kore-compiler). No editar.
package tutorial.tasks

import com.gucodero.kore.KoreInternalApi
import kotlin.OptIn

/**
 * Generado por Kore: despacha cada intent de [RefreshViewModel] a su `@Action`.
 */
@OptIn(KoreInternalApi::class)
internal suspend fun dispatchRefreshViewModelIntent(viewModel: RefreshViewModel, intent: RefreshIntent) {
  when (intent) {
    is RefreshIntent.Back -> viewModel.back(viewModel.navigatorForAction("tutorial.tasks.RefreshViewModel", "back", emptySet(), emptySet()))
    is RefreshIntent.Request -> viewModel.refresh()
  }
}
