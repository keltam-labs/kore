// Generado por Kore (kore-compiler). No editar.
package tutorial

import com.gucodero.kore.generated.KoreModule__ctutorial_c13_x002dmultimodulo_capp
import com.gucodero.kore.generated.KoreModule__ctutorial_c13_x002dmultimodulo_ctasks
import kotlin.collections.List
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.KoinAppDeclaration

public val koreModules: List<Module>
  get() = listOf(
    KoreModule__ctutorial_c13_x002dmultimodulo_capp.module,
    KoreModule__ctutorial_c13_x002dmultimodulo_ctasks.module,
  )

/**
 * Aplica la configuración de Koin (logger, allowOverride, androidContext y propiedades) antes de cargar
 * [koreModules]. Los módulos adicionales de config también se cargan primero. Si comparten una clave
 * con Kore, gana la definición de Kore o falla el arranque con allowOverride(false). Para reemplazarla,
 * usa loadKoinModules(…) después de startKore() o arranca manualmente con startKoin y carga el reemplazo al final.
 */
public fun startKore(config: KoinAppDeclaration): KoinApplication = startKoin {
  config()
  modules(koreModules)
}

public fun startKore(): KoinApplication = startKore {}
