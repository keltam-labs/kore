// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.tasks.MemoryTaskServer
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.TaskStore
import tutorial.tasks.TasksLocalDS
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
)
public object KoreModule__ctutorial_c11_x002dinyeccion_capp {
  public val module: Module = module {
        single { MemoryTaskServer() }
        single { TaskStore() }
        factory<TitlePolicy>(named("task-title")) { taskTitlePolicy() }
        factory { TasksLocalDS(
            store = get(),
        ) }
        factory { TasksRemoteDS(
            server = get(),
        ) }
        factory<TasksRepository> { TasksRepositoryImpl(
            remote = get(),
            cache = get(),
        ) }
        factory { SaveTaskUC(
            repository = get(),
            policy = get(named("task-title")),
        ) }
        viewModel {
          RefreshViewModel(
            handle = get(),
          ).also { viewModel -> viewModel.bindKoreIntents { intent -> dispatchRefreshViewModelIntent(viewModel, intent) } }
        }
        viewModel {
          TasksViewModel(
            handle = get(),
            repository = get(),
            saveTask = get(),
          ).also { viewModel -> viewModel.bindKoreIntents { intent -> dispatchTasksViewModelIntent(viewModel, intent) } }
        }
      }
}
