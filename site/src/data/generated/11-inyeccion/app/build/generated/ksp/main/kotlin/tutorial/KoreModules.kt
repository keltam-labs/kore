// Generado por Kore (kore-compiler). No editar.
package tutorial

import com.gucodero.kore.generated.KoreModule__ctutorial_c11_x002dinyeccion_capp
import com.gucodero.kore.generated.KoreSpec__ctutorial_c11_x002dinyeccion_capp
import kotlin.String
import kotlin.collections.List
import org.koin.core.module.Module

public val koreModules: List<Module>
  get() = listOf(
    KoreModule__ctutorial_c11_x002dinyeccion_capp.module,
  )

/**
 * Kore spec en JSON de la app y los módulos que carga.
 */
public val koreSpec: String
  get() = KoreSpec__ctutorial_c11_x002dinyeccion_capp.moduleSpecs.entries.sortedBy { it.key }.joinToString(prefix = "{\"schemaVersion\":1,\"modules\":[", postfix = "]}") { it.value }

/**
 * Devuelve el JSON del Kore spec para guardarlo o compartirlo.
 */
public fun koreSpecToJson(): String = koreSpec
