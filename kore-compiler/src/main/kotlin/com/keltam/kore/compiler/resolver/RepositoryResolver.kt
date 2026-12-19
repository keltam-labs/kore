package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.keltam.kore.compiler.model.LayerNames

/** Comprueba la implementación y la registra únicamente por su interfaz de repositorio. */
internal object RepositoryResolver {
    fun resolve(
        declaration: KSClassDeclaration,
        queues: RepositoryQueueResolver,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val name = declaration.displayName()
        val params = declaration.constructorParams(
            annotation = "@Repository",
            logger = logger,
        )
        val expected = LayerNames.repositoryInterface(name = declaration.simpleName.asString())
        if (expected == null) {
            logger.error(
                message = "@Repository $name debe llamarse <Base>RepositoryImpl",
                symbol = declaration,
            )
            return null
        }

        val matches = declaration.superTypes
            .map { it.resolve() }
            .filter { type ->
                !type.isError && (type.declaration.expandedDeclaration() as? KSClassDeclaration)?.let {
                    it.classKind == ClassKind.INTERFACE && it.simpleName.asString() == expected
                } == true
            }.toList()
        if (matches.size != 1) {
            logger.error(
                message = "@Repository $name debe implementar directamente una única interfaz $expected",
                symbol = declaration,
            )
            return null
        }
        if (params == null) {
            return null
        }
        val contract = matches.single()
        val definition = declaration.factoryDefinition(
            params = params,
            registeredType = contract,
        )
        val queued = queues.resolve(
            implementation = declaration,
            contract = contract,
        )
        return definition.copy(spec = definition.spec.copy(queued = queued))
    }
}
