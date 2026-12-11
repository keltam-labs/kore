package com.gucodero.kore.compiler.model

import com.gucodero.kore.compiler.KoreNames
import com.squareup.kotlinpoet.ClassName

/** Los datos de un módulo y de todo lo que incluye, con el id original de cada registro. */
internal data class ModuleHint(
    val id: String,
    val type: ClassName,
    val provided: List<ProvidedInstance>,
    val required: List<RequiredInstance>,
    val includes: List<String>,
    val featureEntry: String? = null,
    val hasSpec: Boolean = false,
    val hasDestinations: Boolean = false,
    val destinations: List<DestinationHint> = emptyList(),
    val navigationBindings: List<NavigationBindingHint> = emptyList(),
    val requiredNavigationKeys: List<String> = emptyList(),
    val navigationKeys: List<String> = emptyList(),
    val httpClients: List<ProvidedInstance> = emptyList(),
    val remoteClients: List<RemoteClientRequirement> = emptyList(),
) {
    val specType: ClassName get() = ClassName(type.packageName, "KoreSpec_" + type.simpleName.removePrefix("KoreModule_"))

    val destinationType: ClassName
        get() = ClassName(type.packageName, "KoreDestinations_" + type.simpleName.removePrefix("KoreModule_"))

    companion object {
        /**
         * Conserva los alfanuméricos ASCII y codifica cada unidad UTF-16 restante: `__` para `_`, `_c` para
         * `:` y `_x` seguido de cuatro dígitos hexadecimales para las demás. Cada escape empieza con `_`.
         */
        fun typeOf(id: String): ClassName = ClassName(
            KoreNames.GENERATED_PACKAGE,
            buildString {
                append("KoreModule_")
                id.forEach { char ->
                    when (char) {
                        in 'a'..'z', in 'A'..'Z', in '0'..'9' -> append(char)
                        '_' -> append("__")
                        ':' -> append("_c")
                        else -> append("_x").append(char.code.toString(16).padStart(4, '0'))
                    }
                }
            },
        )
    }
}

internal data class RemoteClientRequirement(val client: String?, val contract: String)

internal data class RequiredInstance(val requirement: KtorfitRequirement, val origin: String?)

internal data class DestinationHint(val module: String, val route: String, val serialName: String)

internal data class NavigationBindingHint(val key: String, val implementation: String, val module: String)
