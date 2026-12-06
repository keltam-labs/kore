// Generado por Kore (kore-compiler). No editar.
package tutorial

import com.gucodero.kore.generated.KoreModule__ctutorial_c11_x002dinyeccion_capp
import kotlin.collections.List
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.KoinAppDeclaration

public val koreModules: List<Module>
  get() = listOf(
    KoreModule__ctutorial_c11_x002dinyeccion_capp.module,
  )

public fun startKore(config: KoinAppDeclaration): KoinApplication = startKoin {
  modules(koreModules)
  config()
}

public fun startKore(): KoinApplication = startKore {}
