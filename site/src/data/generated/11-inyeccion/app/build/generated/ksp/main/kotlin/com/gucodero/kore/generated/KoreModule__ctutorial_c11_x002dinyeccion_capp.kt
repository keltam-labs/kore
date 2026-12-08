// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import com.gucodero.kore.navigation.KoreDestination
import com.gucodero.kore.navigation.KoreDestinationRegistry
import com.gucodero.kore.navigation.KoreGuardEntry
import com.gucodero.kore.navigation.KoreNavigation
import com.gucodero.kore.navigation.KoreShellEntry
import com.gucodero.kore.navigation.KoreTransitionEntry
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.tasks.RefreshIntent
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.TaskStore
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksRepository
import tutorial.tasks.TasksRepositoryImpl
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy
import tutorial.tasks.dispatchRefreshViewModelIntent
import tutorial.tasks.dispatchTasksViewModelIntent
import tutorial.tasks.taskTitlePolicy

@KoreModuleHint(
  id = ":tutorial:11-inyeccion:app",
  provided = [],
  providedBy = [],
  requiredBy = [],
  required = [],
  requiredFrom = [],
  includes = [],
  hasSpec = true,
  hasDestinations = true,
  destinationModules = [":tutorial:11-inyeccion:app", ":tutorial:11-inyeccion:app"],
  destinationRoutes = ["tutorial.tasks.TasksRoute", "tutorial.tasks.RefreshRoute"],
  destinationTypes = ["tutorial.tasks.TasksRoute", "tutorial.tasks.RefreshRoute"],
)
public object KoreModule__ctutorial_c11_x002dinyeccion_capp {
  internal val destinationRegistry: KoreDestinationRegistry by
      lazy { KoreSpec__ctutorial_c11_x002dinyeccion_capp.moduleDestinationProviders.entries.sortedBy { it.key }.flatMap { it.value() }.let { entries -> KoreDestinationRegistry(entries.filterIsInstance<KoreDestination>(), entries.filterIsInstance<KoreShellEntry>(), entries.filterIsInstance<KoreTransitionEntry>(), entries.filterIsInstance<KoreGuardEntry>()) } }

  public val module: Module = module {
        single { TaskStore() }
        factory<TitlePolicy>(named("task-title")) { taskTitlePolicy() }
        factory { TasksRemoteDS(
            store = get(),
        ) }
        factory<TasksRepository> { TasksRepositoryImpl(
            remote = get(),
        ) }
        factory { SaveTaskUC(
            repository = get(),
            policy = get(named("task-title")),
        ) }
        viewModel {
          RefreshViewModel(
            handle = get(),
          ).also { viewModel -> viewModel.bindKoreIntents(null, { result -> result is RefreshIntent.Back || result is RefreshIntent.Request }) { intent -> dispatchRefreshViewModelIntent(viewModel, intent) } }
        }
        viewModel {
          TasksViewModel(
            handle = get(),
            repository = get(),
            saveTask = get(),
          ).also { viewModel -> viewModel.bindKoreIntents(null, { result -> result is TasksIntent.Add || result is TasksIntent.AskDelete || result is TasksIntent.Delete || result is TasksIntent.Draft || result is TasksIntent.Edit || result is TasksIntent.Init || result is TasksIntent.OpenRefresh || result is TasksIntent.Reload || result is TasksIntent.ReloadFromSignal || result is TasksIntent.Save }) { intent -> dispatchTasksViewModelIntent(viewModel, intent) } }
        }
        single(createdAtStart = true) { destinationRegistry }
        single { KoreNavigation() }
      }
}
