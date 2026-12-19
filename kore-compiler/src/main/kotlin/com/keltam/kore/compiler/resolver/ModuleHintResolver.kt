package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.DestinationHint
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.NavigationBindingHint
import com.keltam.kore.compiler.model.ProvidedInstance
import com.keltam.kore.compiler.model.RemoteClientRequirement
import com.squareup.kotlinpoet.ksp.toClassName

/** Lee las pistas compiladas que están en el classpath de este módulo. */
internal object ModuleHintResolver {
    @OptIn(KspExperimental::class)
    fun discover(resolver: Resolver): List<ModuleHint> = resolver
        .getDeclarationsFromPackage(KoreNames.GENERATED_PACKAGE)
        .filterIsInstance<KSClassDeclaration>()
        .filter { it.containingFile == null && it.classKind == ClassKind.OBJECT }
        .mapNotNull(::read)
        .sortedBy { it.id }
        .toList()

    private fun read(declaration: KSClassDeclaration): ModuleHint? {
        val hint = declaration.findAnnotation(KoreNames.MODULE_HINT.canonicalName) ?: return null
        val id = hint.argument("id") as? String ?: return null
        val httpClientsBy = hint.strings("httpClientsBy")
        val remoteClientModules = hint.strings("remoteClientModules")
        return ModuleHint(
            id = id,
            type = declaration.toClassName(),
            httpClients = hint.strings("httpClients").mapIndexed { index, name ->
                ProvidedInstance(name.ifEmpty { null }, httpClientsBy.getOrElse(index) { id })
            },
            remoteClients = hint
                .strings("remoteClients")
                .zip(hint.strings("remoteClientsBy"))
                .mapIndexed { index, (name, contract) ->
                    RemoteClientRequirement(
                        name.ifEmpty { null },
                        contract,
                        remoteClientModules.getOrElse(index) { id },
                    )
                },
            includes = hint.strings("includes"),
            hasDestinations = hint.argument("hasDestinations") == true,
            destinations = hint
                .strings("destinationModules")
                .zip(hint.strings("destinationRoutes"))
                .zip(
                    hint.strings("destinationTypes"),
                ) { (module, route), type -> DestinationHint(module, route, type) },
            navigationBindings = hint
                .strings("navigationBindingKeys")
                .zip(hint.strings("navigationImplementations"))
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
