package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.ClassName

/** Un `@KoreModel` ya validado: lo que hace falta para generar su `when` y su `viewModel { }`. */
internal data class ViewModelSpec(
    val viewModel: ClassName,
    val intent: ClassName,
    val actions: List<ActionSpec>,
    val constructorParams: List<InjectedParamSpec>,
    val dispatchable: Boolean = false,
) {
    private val baseName = viewModel.simpleNames.joinToString(separator = "")
    val dispatchFileName: String get() = "${baseName}Dispatch"
    val decoderName: String get() = "decode${baseName}Intent"

    /** La función generada que despacha los intents: una por ViewModel, con nombre propio. */
    val dispatchFunctionName: String get() = "dispatch${baseName}Intent"
}

/** Una función `@Action`: atiende [intent] llamando a [functionName], con los parámetros de la acción. */
internal data class ActionSpec(
    val intent: ClassName,
    val functionName: String,
    val takesIntent: Boolean,
    val takesNavigator: Boolean = false,
    val navigatesTo: List<NavigationRouteSpec> = emptyList(),
    val returnsResult: List<ClassName> = emptyList(),
    val driver: Boolean = true,
)

internal data class NavigationRouteSpec(
    val type: ClassName,
    val serialName: String,
)

/**
 * Un parámetro que se pide a Koin para un ViewModel, caso de uso, repositorio, fuente de datos o definición con
 * `@Single`, `@Factory` o `@HttpClientInstance`. [qualifier] sale de `@Named` y, si es [nullable], se pide con `getOrNull()`.
 */
internal data class InjectedParamSpec(
    val name: String,
    val qualifier: String?,
    val nullable: Boolean,
)

/** El punto de entrada de Kore en un módulo Gradle: `@Kore` (con sus `@KoreModule`) o `@KoreModule`. */
internal sealed interface EntryPointSpec {
    val entry: ClassName

    /** Si la clase es pública: el registro generado sobre ella es `public`, y si no, `internal`. */
    val isPublic: Boolean

    /** La app: genera `val <Entrada>.koinModules: List<Module>` con el suyo y el de cada `@KoreModule` listado. */
    data class App(
        override val entry: ClassName,
        override val isPublic: Boolean,
        val subModules: List<ClassName>,
    ) : EntryPointSpec

    /** Una feature: genera `val <Entrada>.koinModule: Module`. Siempre es pública: la app la lee. */
    data class Feature(
        override val entry: ClassName,
    ) : EntryPointSpec {
        override val isPublic: Boolean get() = true
    }
}

/**
 * La clase `<Entrada>Manifest` con `@KoreManifest` y, si corresponde, sus clientes HTTP.
 */
internal data class KoreManifestSpec(
    val module: ClassName,
    val httpClients: List<String?> = emptyList(),
    val remoteClients: List<RemoteClientRequirement> = emptyList(),
) {
    val manifestClass: ClassName get() = manifestClassOf(module = module)

    companion object {
        /** `<Entrada>Manifest`, en el paquete del `@KoreModule`. */
        fun manifestClassOf(module: ClassName): ClassName = ClassName(
            packageName = module.packageName,
            module.simpleNames.joinToString(separator = "") + "Manifest",
        )
    }
}
