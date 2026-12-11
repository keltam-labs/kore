// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import io.ktor.client.HttpClient
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import tutorial.network.taskClient

@KoreModuleHint(
  id = ":tutorial:13-multimodulo:network",
  includes = [],
  httpClients = [""],
  httpClientsBy = [":tutorial:13-multimodulo:network"],
  hasSpec = true,
)
public object KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork {
  public val module: Module = module {
        single<HttpClient> { taskClient(
            engine = get(),
            baseUrl = get(named("tasks-base-url")),
        ) } onClose { it?.close() }
      }
}
