// Generado por Kore (kore-compiler). No editar.
@file:OptIn(KoreInternalApi::class)

package com.gucodero.kore.generated

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreModuleHint
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlin.OptIn
import org.koin.core.module.Module
import org.koin.dsl.module
import tutorial.network.demoEngine
import tutorial.network.taskClient
import tutorial.network.taskKtorfit

@KoreModuleHint(
  id = ":tutorial:13-multimodulo:network",
  provided = [""],
  providedBy = [":tutorial:13-multimodulo:network"],
  requiredBy = [],
  required = [],
  requiredFrom = [],
  includes = [],
)
public object KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork {
  public val module: Module = module {
        single<Ktorfit> { taskKtorfit(
            client = get(),
        ) }
        single<HttpClientEngine> { demoEngine() }
        single<HttpClient> { taskClient(
            engine = get(),
        ) }
      }
}
