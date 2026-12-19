package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.model.LayerNames
import com.keltam.kore.compiler.model.UseCaseType

/** Comprueba el nombre y la superficie declarada de un caso de uso y lo registra como factory. */
internal object UseCaseResolver {
    fun resolve(
        declaration: KSClassDeclaration,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val name = declaration.displayName()
        val params = declaration.constructorParams("@UseCase", logger)
        val base = LayerNames.useCaseBase(declaration.simpleName.asString())
        if (base == null) {
            logger.error("@UseCase $name debe llamarse <Base>UC", declaration)
        }

        val functions = declaration
            .getDeclaredFunctions()
            .filter { it.simpleName.asString() != "<init>" && it.origin != Origin.SYNTHETIC }
            .toList()
        val invokes = functions.filter {
            it.simpleName.asString() == "invoke" && it.getVisibility() == Visibility.PUBLIC && it.isOperatorInvoke()
        }
        if (invokes.size !=
            1
        ) {
            logger.error("@UseCase $name debe declarar una sola función pública operator fun invoke", declaration)
        }

        val otherMembers = (functions - invokes.toSet()).asSequence() + declaration.getDeclaredProperties()
        val exposed = otherMembers
            .filter {
                it.getVisibility() != Visibility.PRIVATE &&
                    Modifier.OVERRIDE !in it.modifiers
            }.toList()
        exposed.forEach {
            logger.error("@UseCase $name debe declarar como private el miembro ${it.simpleName.asString()}", it)
        }

        var valid = params != null && base != null && invokes.size == 1 && exposed.isEmpty()
        val packageName = declaration.packageName.asString()
        invokes.forEach { invoke ->
            val ownParams = invoke.parameters.mapNotNull { parameter ->
                parameter.type
                    .resolve()
                    .asUseCaseType(includeArguments = false)
                    .ownClass(packageName, name)
                    ?.let { parameter to it }
            }
            if (ownParams.size > 1) {
                logger.error(
                    "@UseCase $name admite a lo sumo un parámetro de invoke de una clase del mismo paquete",
                    invoke,
                )
                valid = false
            }
            if (base != null) {
                val expectedParams = LayerNames.params(base)
                ownParams.filter { (_, type) -> type != expectedParams }.forEach { (parameter, type) ->
                    logger.error(
                        "@UseCase $name: la clase de parámetros $type debe llamarse $expectedParams",
                        parameter,
                    )
                    valid = false
                }
                val expectedResult = LayerNames.result(base)
                val result = invoke.returnType
                result
                    ?.resolve()
                    ?.asUseCaseType(includeArguments = true)
                    ?.ownClasses(packageName, name)
                    .orEmpty()
                    .filter { it != expectedResult }
                    .forEach { type ->
                        logger.error(
                            "@UseCase $name: la clase de resultado $type debe llamarse $expectedResult",
                            result,
                        )
                        valid = false
                    }
            }
        }

        return if (valid && params != null) declaration.factoryDefinition(params) else null
    }

    private fun KSType.asUseCaseType(
        includeArguments: Boolean,
        substitutions: Map<KSTypeParameter, UseCaseType> = emptyMap(),
    ): UseCaseType {
        if (isError) {
            return UseCaseType()
        }
        val target = declaration
        if (target is KSTypeParameter) {
            return substitutions[target] ?: UseCaseType()
        }
        if (target is KSTypeAlias) {
            val argumentsOfAlias = target.typeParameters.zip(arguments).associate { (parameter, argument) ->
                parameter to (argument.type?.resolve()?.asUseCaseType(includeArguments, substitutions) ?: UseCaseType())
            }
            return target.type.resolve().asUseCaseType(includeArguments, argumentsOfAlias)
        }
        val ownClass = (target as? KSClassDeclaration)?.takeIf {
            it.classKind in setOf(ClassKind.CLASS, ClassKind.ENUM_CLASS, ClassKind.INTERFACE, ClassKind.OBJECT)
        }
        return UseCaseType(
            className = ownClass?.simpleName?.asString(),
            packageName = ownClass?.packageName?.asString(),
            enclosingClasses = generateSequence(ownClass?.parentDeclaration) { it.parentDeclaration }
                .map(KSDeclaration::displayName)
                .toList(),
            arguments = if (includeArguments) {
                arguments.mapNotNull { it.type?.resolve()?.asUseCaseType(true, substitutions) }
            } else {
                emptyList()
            },
        )
    }
}

internal fun KSFunctionDeclaration.isOperatorInvoke(): Boolean = Modifier.OPERATOR in modifiers ||
    (Modifier.OVERRIDE in modifiers && (findOverridee() as? KSFunctionDeclaration)?.isOperatorInvoke() == true)
