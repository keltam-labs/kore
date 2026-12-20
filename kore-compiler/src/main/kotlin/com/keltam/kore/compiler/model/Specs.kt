package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.ClassName

/** A validated `@KoreModel` with the information needed to generate its `when` and `viewModel { }`. */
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

    /** The generated intent dispatch function, uniquely named for each ViewModel. */
    val dispatchFunctionName: String get() = "dispatch${baseName}Intent"
}

/** An `@Action` that handles [intent] by calling [functionName] with the action parameters. */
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
 * A parameter supplied by Koin for a ViewModel, use case, repository, data source or definition annotated with
 * `@Single`, `@Factory` or `@HttpClientInstance`. [qualifier] comes from `@Named`. A [nullable] parameter uses
 * `getOrNull()`.
 */
internal data class InjectedParamSpec(
    val name: String,
    val qualifier: String?,
    val nullable: Boolean,
)

/** A Gradle module's Kore entry point, either `@Kore` with its modules or `@KoreModule`. */
internal sealed interface EntryPointSpec {
    val entry: ClassName

    /** Public classes generate public registrations. Other registrations are internal. */
    val isPublic: Boolean

    /** The app generates `val <Entry>.koinModules: List<Module>` for itself and each listed `@KoreModule`. */
    data class App(
        override val entry: ClassName,
        override val isPublic: Boolean,
        val subModules: List<ClassName>,
    ) : EntryPointSpec

    /** A feature module generates `val <Entry>.koinModule: Module`. The app needs public access. */
    data class Feature(
        override val entry: ClassName,
    ) : EntryPointSpec {
        override val isPublic: Boolean get() = true
    }
}

/** The `<Entry>Manifest` class with `@KoreManifest` and any HTTP clients. */
internal data class KoreManifestSpec(
    val module: ClassName,
    val httpClients: List<String?> = emptyList(),
    val remoteClients: List<RemoteClientRequirement> = emptyList(),
) {
    val manifestClass: ClassName get() = manifestClassOf(module = module)

    companion object {
        /** `<Entry>Manifest` in the package of the `@KoreModule`. */
        fun manifestClassOf(module: ClassName): ClassName = ClassName(
            packageName = module.packageName,
            module.simpleNames.joinToString(separator = "") + "Manifest",
        )
    }
}
