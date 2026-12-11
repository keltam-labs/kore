// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import com.gucodero.kore.sync.koreSyncModule
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.tasks.RefreshIntent
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.TasksIntent
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksRemoteDSImpl
import tutorial.tasks.TasksRepository
import tutorial.tasks.TasksRepositoryImpl
import tutorial.tasks.TasksRepositoryQueued
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy
import tutorial.tasks.dispatchRefreshViewModelIntent
import tutorial.tasks.dispatchTasksViewModelIntent
import tutorial.tasks.taskTitlePolicy

@KoreModuleHint(
  id = ":tutorial:13-multimodulo:tasks",
  includes = [":tutorial:13-multimodulo:network"],
  httpClients = [""],
  httpClientsBy = [":tutorial:13-multimodulo:network"],
  remoteClients = [""],
  remoteClientsBy = ["tutorial.tasks.TasksRemoteDS"],
  remoteClientModules = [":tutorial:13-multimodulo:tasks"],
  hasSpec = true,
  hasDestinations = true,
  destinationModules = [":tutorial:13-multimodulo:tasks", ":tutorial:13-multimodulo:tasks"],
  destinationRoutes = ["tutorial.tasks.TasksRoute", "tutorial.tasks.RefreshRoute"],
  destinationTypes = ["tutorial.tasks.TasksRoute", "tutorial.tasks.RefreshRoute"],
)
public object KoreModule__ctutorial_c13_x002dmultimodulo_ctasks {
  public val module: Module = module {
    includes(KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork.module, koreSyncModule)
    factory<TitlePolicy>(named("task-title")) { taskTitlePolicy() }
    factory<TasksRemoteDS> { TasksRemoteDSImpl(
        client = get(),
        errorMapper = getOrNull(),
    ) }
    factory<TasksRepository> { TasksRepositoryQueued(TasksRepositoryImpl(
        remote = get(),
    ), get()) }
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
  }
}
