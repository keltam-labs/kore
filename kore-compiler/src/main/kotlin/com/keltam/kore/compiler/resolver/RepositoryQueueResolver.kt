package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSCallableReference
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDefNonNullReference
import com.google.devtools.ksp.symbol.KSDynamicReference
import com.google.devtools.ksp.symbol.KSFunction
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSParenthesizedReference
import com.google.devtools.ksp.symbol.KSReferenceElement
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.QueuedFunctionSpec
import com.keltam.kore.compiler.model.QueuedRepositorySpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.toTypeParameterResolver

/** Resuelve las funciones que esperan turno y lee las anotaciones de su implementación. */
internal class RepositoryQueueResolver(
    private val resolver: Resolver,
    private val logger: TrackingLogger,
) {
    private val sharedKeys = mutableMapOf<String, List<KSType>>()
    private val wrapperOwners = mutableMapOf<ClassName, KSClassDeclaration>()
    private val structuralKeys = setOf(
        "kotlin.Boolean",
        "kotlin.Char",
        "kotlin.String",
        "kotlin.Byte",
        "kotlin.Short",
        "kotlin.Int",
        "kotlin.Long",
        "kotlin.Float",
        "kotlin.Double",
        "kotlin.UByte",
        "kotlin.UShort",
        "kotlin.UInt",
        "kotlin.ULong",
    )

    fun validatePlacement() {
        for ((annotation, name) in listOf(
            KoreNames.CONCURRENT to "@Concurrent",
            KoreNames.QUEUE_KEY to "@QueueKey",
            KoreNames.SHARED_QUEUE to "@SharedQueue",
        )) {
            resolver
                .getSymbolsWithAnnotation(
                    annotationName = annotation,
                    inDepth = true,
                ).forEach { symbol ->
                    val repository = when (symbol) {
                        is KSClassDeclaration -> symbol
                        is KSFunctionDeclaration -> symbol.parentDeclaration
                        is KSValueParameter -> (symbol.parent as? KSFunctionDeclaration)?.parentDeclaration
                        else -> null
                    } as? KSClassDeclaration
                    if (repository?.findAnnotation(fqn = KoreNames.REPOSITORY) == null) {
                        val declaration = when (symbol) {
                            is KSClassDeclaration -> symbol.displayName()
                            is KSFunctionDeclaration -> symbol.displayName()
                            is KSValueParameter -> {
                                val function = symbol.parent as? KSFunctionDeclaration
                                "${function?.displayName().orEmpty()}(${symbol.name?.asString()})"
                            }
                            else -> symbol.toString()
                        }
                        logger.error(
                            message = "$name $declaration va en una implementación @Repository",
                            symbol = symbol,
                        )
                    }
                }
        }
    }

    fun resolve(
        implementation: KSClassDeclaration,
        contract: KSType,
    ): QueuedRepositorySpec? {
        val repository = contract.declaration.expandedDeclaration() as KSClassDeclaration
        // asMemberOf necesita un tipo de clase. La implementación conserva la sustitución del alias.
        val owner = if (contract.declaration is KSTypeAlias) implementation.asStarProjectedType() else contract
        val members = repository
            .getAllFunctions()
            .filter { it.getVisibility() != Visibility.PRIVATE }
            .toList()
        val overrides = implementation.declarations.filterIsInstance<KSFunctionDeclaration>().toList()
        val overridesByMember = members.associateWith { member ->
            overrides.firstOrNull {
                it.simpleName == member.simpleName &&
                    resolver.overrides(
                        overrider = it,
                        overridee = member,
                    )
            }
        }
        val recognized = overridesByMember.values.toSet()
        overrides.filterNot { it in recognized }.forEach { function ->
            function.queueAnnotations().forEach { annotation ->
                val declaration = "${implementation.displayName()}.${function.simpleName.asString()}"
                logger.error(
                    message = "$annotation $declaration debe sobrescribir una función de ${repository.displayName()}",
                    symbol = function,
                )
            }
        }

        val concurrentClass = implementation.findAnnotation(fqn = KoreNames.CONCURRENT) != null
        val queuesAvailable = resolver.getClassDeclarationByName(
            name = resolver.getKSNameFromString(name = KoreNames.CALL_QUEUES.canonicalName),
        ) != null
        val functions = members.mapNotNull { member ->
            val override = overridesByMember[member]
            val label = override?.displayName() ?: "${implementation.displayName()}.${member.simpleName.asString()}"
            val node = override ?: implementation
            val signature = member.takeIf { Modifier.SUSPEND in it.modifiers }?.asMemberOf(containing = owner)
            val queuedBySignature = signature != null && signature.returnType?.isFlow() != true
            val concurrent = override?.findAnnotation(fqn = KoreNames.CONCURRENT) != null
            val keyParams = override?.parameters.orEmpty().mapIndexedNotNull { index, parameter ->
                index.takeIf { parameter.findAnnotation(fqn = KoreNames.QUEUE_KEY) != null }
            }
            val shared = override?.findAnnotation(fqn = KoreNames.SHARED_QUEUE)
            if (concurrent && (!queuedBySignature || concurrentClass)) {
                logger.error(
                    message = "@Concurrent $label sobra: la función ya pasa directo",
                    symbol = node,
                )
            }
            if (!queuedBySignature || concurrent || concurrentClass) {
                if (keyParams.isNotEmpty()) {
                    logger.error(
                        message = "@QueueKey $label requiere una función en cola",
                        symbol = node,
                    )
                }
                if (shared != null) {
                    logger.error(
                        message = "@SharedQueue $label requiere una función en cola",
                        symbol = node,
                    )
                }
                return@mapNotNull null
            }
            if (!queuesAvailable) {
                logger.error(
                    message = "@Repository $label necesita kore-sync: aplica el plugin de Kore " +
                        "o agrega kore-sync al classpath. @Concurrent saca la función de la cola",
                    symbol = node,
                )
                return@mapNotNull null
            }
            for (index in keyParams) {
                val parameter = checkNotNull(value = override).parameters[index]
                if (parameter.isVararg || !parameter.type.resolve().hasStructuralEquality()) {
                    logger.error(
                        message = "@QueueKey $label(${parameter.name?.asString()}) " +
                            "requiere un tipo con igualdad estructural",
                        symbol = parameter,
                    )
                }
            }
            val marker = (
                shared?.argument(
                    name = "marker",
                ) as? KSType
            )?.declaration?.expandedDeclaration()?.qualifiedName?.asString()
            if (shared != null && marker == null) {
                logger.error(
                    message = "@SharedQueue $label necesita una clase marcadora con nombre calificado",
                    symbol = node,
                )
                return@mapNotNull null
            }

            val queuedSignature = checkNotNull(value = signature)
            val function = runCatching {
                member.queuedFunction(
                    signature = queuedSignature,
                    repository = repository.displayName(),
                    sharedKey = marker?.let { "shared:$it" },
                    keyParams = keyParams,
                )
            }.getOrElse {
                logger.error(
                    message = "@Repository $label tiene una firma que Kore no puede reproducir: " +
                        "marca la función con @Concurrent",
                    symbol = node,
                )
                return@mapNotNull null
            }

            if (marker != null) {
                val shape = keyParams.map { checkNotNull(value = queuedSignature.parameterTypes[it]) }
                val previous = sharedKeys.putIfAbsent(marker, shape)
                if (previous != null && previous != shape) {
                    logger.error(
                        message = "@SharedQueue $label: las funciones con $marker comparten cola solo si usan " +
                            "los mismos @QueueKey (cantidad y tipos en el mismo orden) o ninguno",
                        symbol = node,
                    )
                }
            }
            function
        }

        if (functions.isEmpty()) {
            return null
        }
        val name = implementation
            .toClassName()
            .simpleNames
            .joinToString(separator = "_")
            .removeSuffix(suffix = "Impl") + "Queued"
        val type = ClassName(
            packageName = implementation.packageName.asString(),
            name,
        )
        val existing = resolver.getClassDeclarationByName(
            name = resolver.getKSNameFromString(name = type.canonicalName),
        )
        val otherOwner = wrapperOwners.putIfAbsent(type, implementation)
        if (existing != null || otherOwner != null) {
            val conflict =
                otherOwner?.let { "es el envoltorio de ${it.displayName()}" } ?: "ya existe una clase con ese nombre"
            logger.error(
                message = "@Repository ${implementation.displayName()} no puede " +
                    "generar ${type.canonicalName}: $conflict",
                symbol = implementation,
            )
        }
        val names = (members.asSequence() + repository.getAllProperties()).map { it.simpleName.asString() }.toSet()
        return QueuedRepositorySpec(
            type = type,
            contract = contract.toTypeName(),
            functions = functions,
            memberNames = names,
        )
    }

    private fun KSFunctionDeclaration.queuedFunction(
        signature: KSFunction,
        repository: String,
        sharedKey: String?,
        keyParams: List<Int>,
    ): QueuedFunctionSpec {
        // La llamada delegada requiere un receptor de despacho explícito sin extensión ni contexto.
        check(value = !signature.isError && extensionReceiver == null && contextParameters.isEmpty())
        check(value = this.parameters.all { it.type.element.canRender() } && returnType?.element.canRender())
        check(value = signature.typeParameters.all { variable -> variable.bounds.all { it.element.canRender() } })
        val typeParameters = signature.typeParameters.toTypeParameterResolver()
        val parameters = this.parameters.mapIndexed { index, parameter ->
            val type = checkNotNull(value = signature.parameterTypes[index])
            val rendered = if (type == parameter.type.resolve()) {
                parameter.type.toTypeName(typeParamResolver = typeParameters)
            } else {
                type.toTypeName(typeParamResolver = typeParameters)
            }
            ParameterSpec
                .builder(
                    name = checkNotNull(value = parameter.name).asString(),
                    type = rendered,
                ).apply {
                    if (parameter.isVararg) {
                        addModifiers(KModifier.VARARG)
                    }
                }.build()
        }
        val returnType = checkNotNull(value = signature.returnType)
        val returnReference = checkNotNull(value = this.returnType)
        val result = if (returnType == returnReference.resolve()) {
            returnReference.toTypeName(typeParamResolver = typeParameters)
        } else {
            returnType.toTypeName(typeParamResolver = typeParameters)
        }
        val name = simpleName.asString()
        val variables = signature.typeParameters.map { typeParameters[it.name.asString()] }
        val types = parameters.joinToString(separator = ",") {
            if (KModifier.VARARG in it.modifiers) "vararg ${it.type}" else it.type.toString()
        }
        val bounds = if (variables.isEmpty()) {
            ""
        } else {
            variables.joinToString(
                separator = ",",
                prefix = "<",
                postfix = ">",
            ) { variable ->
                variable.name + ":" + variable.bounds.joinToString(separator = "&")
            }
        }
        return QueuedFunctionSpec(
            name = name,
            modifiers = listOfNotNull(
                KModifier.OPERATOR.takeIf { Modifier.OPERATOR in modifiers },
                KModifier.INFIX.takeIf { Modifier.INFIX in modifiers },
            ),
            parameters = parameters,
            result = result,
            typeVariables = variables,
            baseKey = sharedKey ?: "$repository#$name($types)$bounds",
            keyParameters = keyParams.map { parameters[it].name },
            optInMarkers = optInMarkers(signature = signature),
        )
    }

    private fun KSReferenceElement?.canRender(): Boolean = when (this) {
        is KSDefNonNullReference, is KSDynamicReference -> false
        is KSParenthesizedReference -> element.canRender()
        is KSCallableReference -> receiverType?.element.canRender() && returnType.element.canRender() &&
            functionParameters.all { it.type.element.canRender() }
        else -> this?.typeArguments.orEmpty().all { it.type?.element.canRender() }
    }

    private fun KSFunctionDeclaration.queueAnnotations(): List<String> = listOfNotNull(
        "@Concurrent".takeIf { findAnnotation(fqn = KoreNames.CONCURRENT) != null },
        "@SharedQueue".takeIf { findAnnotation(fqn = KoreNames.SHARED_QUEUE) != null },
        "@QueueKey".takeIf { parameters.any { it.findAnnotation(fqn = KoreNames.QUEUE_KEY) != null } },
    )

    private fun KSFunctionDeclaration.optInMarkers(signature: KSFunction): Set<ClassName> = buildSet {
        fun collect(symbol: KSAnnotated) {
            symbol.annotations.forEach { annotation ->
                val marker = annotation.annotationType
                    .resolve()
                    .declaration
                    .expandedDeclaration() as? KSClassDeclaration
                if (marker?.findAnnotation(fqn = "kotlin.RequiresOptIn") != null) {
                    add(element = marker.toClassName())
                }
            }
        }

        val visited = mutableSetOf<KSType>()

        fun visit(type: KSType) {
            if (!visited.add(element = type)) {
                return
            }
            when (val declaration = type.declaration) {
                is KSClassDeclaration -> collect(symbol = declaration)
                is KSTypeAlias -> visit(type = declaration.type.resolve())
                is KSTypeParameter -> declaration.bounds.forEach { visit(type = it.resolve()) }
            }
            type.arguments.forEach { it.type?.resolve()?.let(block = ::visit) }
        }

        collect(symbol = this@optInMarkers)
        signature.parameterTypes.filterNotNull().forEach(action = ::visit)
        signature.returnType?.let(block = ::visit)
        signature.typeParameters.forEach { parameter -> parameter.bounds.forEach { visit(type = it.resolve()) } }
    }

    private fun KSType.isFlow(): Boolean = when (val type = declaration.expandedDeclaration()) {
        is KSClassDeclaration -> type.isOrExtends(qualifiedName = "kotlinx.coroutines.flow.Flow")
        is KSTypeParameter -> type.bounds.any { it.resolve().isFlow() }
        else -> false
    }

    private fun KSType.hasStructuralEquality(): Boolean {
        val type = declaration.expandedDeclaration() as? KSClassDeclaration ?: return false
        return type.displayName() in structuralKeys || type.classKind == ClassKind.ENUM_CLASS ||
            Modifier.DATA in type.modifiers || Modifier.VALUE in type.modifiers || Modifier.INLINE in type.modifiers
    }
}
