package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.DestinationHint
import com.gucodero.kore.compiler.model.KtorfitRequirement
import com.gucodero.kore.compiler.model.ModuleHint
import com.gucodero.kore.compiler.model.NavigationBindingHint
import com.gucodero.kore.compiler.model.ProvidedInstance
import com.gucodero.kore.compiler.model.RequiredInstance
import com.gucodero.kore.compiler.model.RemoteClientRequirement
import com.squareup.kotlinpoet.ksp.toClassName

/** Lee las pistas compiladas que están en el classpath de este módulo. */
internal object ModuleHintResolver {

    @OptIn(KspExperimental::class)
    fun discover(resolver: Resolver): List<ModuleHint> =
        resolver.getDeclarationsFromPackage(KoreNames.GENERATED_PACKAGE)
            .filterIsInstance<KSClassDeclaration>()
            .filter { it.containingFile == null && it.classKind == ClassKind.OBJECT }
            .mapNotNull(::read)
            .sortedBy { it.id }
            .toList()

    private fun read(declaration: KSClassDeclaration): ModuleHint? {
        val hint = declaration.findAnnotation(KoreNames.MODULE_HINT.canonicalName) ?: return null
        val id = hint.argument("id") as? String ?: return null
        val httpClientsBy = hint.strings("httpClientsBy")
        val providedBy = hint.strings("providedBy")
        val requiredFrom = hint.strings("requiredFrom")
        val required = hint.strings("required")
        return ModuleHint(
            id = id,
            type = declaration.toClassName(),
            provided = hint.strings("provided").mapIndexed { index, name ->
                ProvidedInstance(name.ifEmpty { null }, providedBy.getOrElse(index) { id })
            },
            required = hint.strings("requiredBy").zip(required).mapIndexed { index, (api, name) ->
                RequiredInstance(KtorfitRequirement(api, name.ifEmpty { null }), requiredFrom.getOrElse(index) { id })
            },
            httpClients = hint.strings("httpClients").mapIndexed { index, name ->
                ProvidedInstance(name.ifEmpty { null }, httpClientsBy.getOrElse(index) { id })
            },
            remoteClients = hint.strings("remoteClients").zip(hint.strings("remoteClientsBy")) { name, contract ->
                RemoteClientRequirement(name.ifEmpty { null }, contract)
            },
            includes = hint.strings("includes"),
            hasDestinations = hint.argument("hasDestinations") == true,
            destinations = hint.strings("destinationModules").zip(hint.strings("destinationRoutes"))
                .zip(hint.strings("destinationTypes")) { (module, route), type -> DestinationHint(module, route, type) },
            navigationBindings = hint.strings("navigationBindingKeys").zip(hint.strings("navigationImplementations"))
                .zip(hint.strings("navigationBindingModules")) { (key, implementation), module ->
                    NavigationBindingHint(key, implementation, module)
                },
            requiredNavigationKeys = hint.strings("requiredNavigationKeys"),
            navigationKeys = hint.strings("navigationKeys"),
            hasSpec = hint.argument("hasSpec") == true,
            featureEntry = (hint.argument("featureEntry") as? String)?.ifEmpty { null },
        )
    }
}
