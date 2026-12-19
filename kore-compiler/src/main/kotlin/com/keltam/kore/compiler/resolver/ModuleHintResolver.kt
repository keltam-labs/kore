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
        .getDeclarationsFromPackage(packageName = KoreNames.GENERATED_PACKAGE)
        .filterIsInstance<KSClassDeclaration>()
        .filter { it.containingFile == null && it.classKind == ClassKind.OBJECT }
        .mapNotNull(transform = ::read)
        .sortedBy { it.id }
        .toList()

    private fun read(declaration: KSClassDeclaration): ModuleHint? {
        val hint = declaration.findAnnotation(fqn = KoreNames.MODULE_HINT.canonicalName) ?: return null
        val id = hint.argument(name = "id") as? String ?: return null
        val httpClientsBy = hint.strings(name = "httpClientsBy")
        val remoteClientModules = hint.strings(name = "remoteClientModules")
        return ModuleHint(
            id = id,
            type = declaration.toClassName(),
            httpClients = hint.strings(name = "httpClients").mapIndexed { index, name ->
                ProvidedInstance(
                    name = name.ifEmpty { null },
                    origin = httpClientsBy.getOrElse(index = index) { id },
                )
            },
            remoteClients = hint
                .strings(name = "remoteClients")
                .zip(other = hint.strings(name = "remoteClientsBy"))
                .mapIndexed { index, (name, contract) ->
                    RemoteClientRequirement(
                        client = name.ifEmpty { null },
                        contract = contract,
                        module = remoteClientModules.getOrElse(index = index) { id },
                    )
                },
            includes = hint.strings(name = "includes"),
            hasDestinations = hint.argument(name = "hasDestinations") == true,
            destinations = hint
                .strings(name = "destinationModules")
                .zip(other = hint.strings(name = "destinationRoutes"))
                .zip(
                    other = hint.strings(name = "destinationTypes"),
                ) { (module, route), type ->
                    DestinationHint(
                        module = module,
                        route = route,
                        serialName = type,
                    )
                },
            navigationBindings = hint
                .strings(name = "navigationBindingKeys")
                .zip(other = hint.strings(name = "navigationImplementations"))
                .zip(other = hint.strings(name = "navigationBindingModules")) { (key, implementation), module ->
                    NavigationBindingHint(
                        key = key,
                        implementation = implementation,
                        module = module,
                    )
                },
            requiredNavigationKeys = hint.strings(name = "requiredNavigationKeys"),
            navigationKeys = hint.strings(name = "navigationKeys"),
            hasSpec = hint.argument(name = "hasSpec") == true,
            featureEntry = (hint.argument(name = "featureEntry") as? String)?.ifEmpty { null },
        )
    }
}
