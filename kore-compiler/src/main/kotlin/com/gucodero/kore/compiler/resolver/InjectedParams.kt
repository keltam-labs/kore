package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSValueParameter
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.InjectedParamSpec

/**
 * Un parámetro de un constructor o función registrados por Kore. Incluye ViewModels, casos de uso, repositorios,
 * fuentes, `@Single`, `@Factory` y `@HttpClientInstance`. Lee el qualifier de `@Named` si lo tiene.
 * Los que tienen valor por defecto no llegan aquí: suelen ser costuras para tests
 * que Koin no conoce, y el código generado pasa los argumentos por nombre, así que omitirlos deja su valor por defecto.
 */
internal fun injectedParamOf(parameter: KSValueParameter): InjectedParamSpec {
    val named = parameter.annotations.firstOrNull { it.shortName.asString() == KoreNames.NAMED_SHORT_NAME }
    val qualifier = (named?.argument("value") ?: named?.arguments?.firstOrNull()?.value) as? String
    return InjectedParamSpec(
        name = parameter.name!!.asString(),
        qualifier = qualifier?.takeIf { it.isNotBlank() },
        nullable = parameter.type.resolve().isMarkedNullable,
    )
}
