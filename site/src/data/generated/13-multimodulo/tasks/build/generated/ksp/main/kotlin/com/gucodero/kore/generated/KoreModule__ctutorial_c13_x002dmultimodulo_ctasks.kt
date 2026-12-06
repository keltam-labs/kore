// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import de.jensklingenberg.ktorfit.Ktorfit
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.tasks.RefreshViewModel
import tutorial.tasks.SaveTaskUC
import tutorial.tasks.TaskStore
import tutorial.tasks.TasksApi
import tutorial.tasks.TasksLocalDS
import tutorial.tasks.TasksRemoteDS
import tutorial.tasks.TasksRepository
import tutorial.tasks.TasksRepositoryImpl
import tutorial.tasks.TasksViewModel
import tutorial.tasks.TitlePolicy
import tutorial.tasks.createTasksApi
import tutorial.tasks.dispatchRefreshViewModelIntent
import tutorial.tasks.dispatchTasksViewModelIntent
import tutorial.tasks.taskTitlePolicy

@KoreModuleHint(
  id = ":tutorial:13-multimodulo:tasks",
  provided = [""],
  providedBy = [":tutorial:13-multimodulo:network"],
  requiredBy = ["tutorial.tasks.TasksApi"],
  required = [""],
  requiredFrom = [":tutorial:13-multimodulo:tasks"],
  includes = [":tutorial:13-multimodulo:network"],
)
public object KoreModule__ctutorial_c13_x002dmultimodulo_ctasks {
  public val module: Module = module {
    includes(KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork.module)
    single<TasksApi> { get<Ktorfit>().createTasksApi() }
    single { TaskStore() }
    factory<TitlePolicy>(named("task-title")) { taskTitlePolicy() }
    factory { TasksLocalDS(
        store = get(),
    ) }
    factory { TasksRemoteDS(
        api = get(),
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
