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
                    annotation,
                    inDepth = true,
                ).forEach { symbol ->
                    val repository = when (symbol) {
                        is KSClassDeclaration -> symbol
                        is KSFunctionDeclaration -> symbol.parentDeclaration
                        is KSValueParameter -> (symbol.parent as? KSFunctionDeclaration)?.parentDeclaration
                        else -> null
                    } as? KSClassDeclaration
                    if (repository?.findAnnotation(KoreNames.REPOSITORY) == null) {
                        val declaration = when (symbol) {
                            is KSClassDeclaration -> symbol.displayName()
                            is KSFunctionDeclaration -> symbol.displayName()
                            is KSValueParameter -> {
                                val function = symbol.parent as? KSFunctionDeclaration
                                "${function?.displayName().orEmpty()}(${symbol.name?.asString()})"
                            }
                            else -> symbol.toString()
                        }
                        logger.error("$name $declaration va en una implementación @Repository", symbol)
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
            overrides.firstOrNull { it.simpleName == member.simpleName && resolver.overrides(it, member) }
        }
        val recognized = overridesByMember.values.toSet()
        overrides.filterNot { it in recognized }.forEach { function ->
            function.queueAnnotations().forEach { annotation ->
                val declaration = "${implementation.displayName()}.${function.simpleName.asString()}"
                logger.error(
                    "$annotation $declaration debe sobrescribir una función de ${repository.displayName()}",
                    function,
                )
            }
        }

        val concurrentClass = implementation.findAnnotation(KoreNames.CONCURRENT) != null
        val queuesAvailable = resolver.getClassDeclarationByName(
            resolver.getKSNameFromString(KoreNames.CALL_QUEUES.canonicalName),
        ) != null
        val functions = members.mapNotNull { member ->
            val override = overridesByMember[member]
            val label = override?.displayName() ?: "${implementation.displayName()}.${member.simpleName.asString()}"
            val node = override ?: implementation
            val signature = member.takeIf { Modifier.SUSPEND in it.modifiers }?.asMemberOf(owner)
            val queuedBySignature = signature != null && signature.returnType?.isFlow() != true
            val concurrent = override?.findAnnotation(KoreNames.CONCURRENT) != null
            val keyParams = override?.parameters.orEmpty().mapIndexedNotNull { index, parameter ->
                index.takeIf { parameter.findAnnotation(KoreNames.QUEUE_KEY) != null }
            }
            val shared = override?.findAnnotation(KoreNames.SHARED_QUEUE)
            if (concurrent && (!queuedBySignature || concurrentClass)) {
                logger.error("@Concurrent $label sobra: la función ya pasa directo", node)
            }
            if (!queuedBySignature || concurrent || concurrentClass) {
                if (keyParams.isNotEmpty()) {
                    logger.error("@QueueKey $label requiere una función en cola", node)
                }
                if (shared != null) {
                    logger.error("@SharedQueue $label requiere una función en cola", node)
                }
                return@mapNotNull null
            }
            if (!queuesAvailable) {
                logger.error(
                    "@Repository $label necesita kore-sync: aplica el plugin de Kore o agrega kore-sync al classpath. @Concurrent saca la función de la cola",
                    node,
                )
                return@mapNotNull null
            }
            for (index in keyParams) {
                val parameter = checkNotNull(override).parameters[index]
                if (parameter.isVararg || !parameter.type.resolve().hasStructuralEquality()) {
                    logger.error(
                        "@QueueKey $label(${parameter.name?.asString()}) requiere un tipo con igualdad estructural",
                        parameter,
                    )
                }
            }
            val marker = (
                shared?.argument(
                    "marker",
                ) as? KSType
            )?.declaration?.expandedDeclaration()?.qualifiedName?.asString()
            if (shared != null && marker == null) {
                logger.error("@SharedQueue $label necesita una clase marcadora con nombre calificado", node)
                return@mapNotNull null
            }

            val queuedSignature = checkNotNull(signature)
            val function = runCatching {
                member.queuedFunction(
                    queuedSignature,
                    repository.displayName(),
                    marker?.let { "shared:$it" },
                    keyParams,
                )
            }.getOrElse {
                logger.error(
                    "@Repository $label tiene una firma que Kore no puede reproducir: marca la función con @Concurrent",
                    node,
                )
                return@mapNotNull null
            }

            if (marker != null) {
                val shape = keyParams.map { checkNotNull(queuedSignature.parameterTypes[it]) }
                val previous = sharedKeys.putIfAbsent(marker, shape)
                if (previous != null && previous != shape) {
                    logger.error(
                        "@SharedQueue $label: las funciones con $marker comparten cola solo si usan " +
                            "los mismos @QueueKey (cantidad y tipos en el mismo orden) o ninguno",
                        node,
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
            .joinToString("_")
            .removeSuffix("Impl") + "Queued"
        val type = ClassName(implementation.packageName.asString(), name)
        val existing = resolver.getClassDeclarationByName(resolver.getKSNameFromString(type.canonicalName))
        val otherOwner = wrapperOwners.putIfAbsent(type, implementation)
        if (existing != null || otherOwner != null) {
            val conflict =
                otherOwner?.let { "es el envoltorio de ${it.displayName()}" } ?: "ya existe una clase con ese nombre"
            logger.error(
                "@Repository ${implementation.displayName()} no puede generar ${type.canonicalName}: $conflict",
                implementation,
            )
        }
        val names = (members.asSequence() + repository.getAllProperties()).map { it.simpleName.asString() }.toSet()
        return QueuedRepositorySpec(type, contract.toTypeName(), functions, names)
    }

    private fun KSFunctionDeclaration.queuedFunction(
        signature: KSFunction,
        repository: String,
        sharedKey: String?,
        keyParams: List<Int>,
    ): QueuedFunctionSpec {
        // La llamada delegada requiere un receptor de despacho explícito sin extensión ni contexto.
        check(!signature.isError && extensionReceiver == null && contextParameters.isEmpty())
        check(this.parameters.all { it.type.element.canRender() } && returnType?.element.canRender())
        check(signature.typeParameters.all { variable -> variable.bounds.all { it.element.canRender() } })
        val typeParameters = signature.typeParameters.toTypeParameterResolver()
        val parameters = this.parameters.mapIndexed { index, parameter ->
            val type = checkNotNull(signature.parameterTypes[index])
            val rendered = if (type == parameter.type.resolve()) {
                parameter.type.toTypeName(typeParameters)
            } else {
                type.toTypeName(typeParameters)
            }
            ParameterSpec
                .builder(checkNotNull(parameter.name).asString(), rendered)
                .apply {
                    if (parameter.isVararg) {
                        addModifiers(KModifier.VARARG)
                    }
                }.build()
        }
        val returnType = checkNotNull(signature.returnType)
        val returnReference = checkNotNull(this.returnType)
        val result = if (returnType == returnReference.resolve()) {
            returnReference.toTypeName(typeParameters)
        } else {
            returnType.toTypeName(typeParameters)
        }
        val name = simpleName.asString()
        val variables = signature.typeParameters.map { typeParameters[it.name.asString()] }
        val types = parameters.joinToString(",") {
            if (KModifier.VARARG in it.modifiers) "vararg ${it.type}" else it.type.toString()
        }
        val bounds = if (variables.isEmpty()) {
            ""
        } else {
            variables.joinToString(",", "<", ">") { variable ->
                variable.name + ":" + variable.bounds.joinToString("&")
            }
        }
        return QueuedFunctionSpec(
            name,
            listOfNotNull(
                KModifier.OPERATOR.takeIf { Modifier.OPERATOR in modifiers },
                KModifier.INFIX.takeIf { Modifier.INFIX in modifiers },
            ),
            parameters,
            result,
            variables,
            sharedKey ?: "$repository#$name($types)$bounds",
            keyParams.map { parameters[it].name },
            optInMarkers(signature),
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
        "@Concurrent".takeIf { findAnnotation(KoreNames.CONCURRENT) != null },
        "@SharedQueue".takeIf { findAnnotation(KoreNames.SHARED_QUEUE) != null },
        "@QueueKey".takeIf { parameters.any { it.findAnnotation(KoreNames.QUEUE_KEY) != null } },
    )

    private fun KSFunctionDeclaration.optInMarkers(signature: KSFunction): Set<ClassName> = buildSet {
        fun collect(symbol: KSAnnotated) {
            symbol.annotations.forEach { annotation ->
                val marker = annotation.annotationType
                    .resolve()
                    .declaration
                    .expandedDeclaration() as? KSClassDeclaration
                if (marker?.findAnnotation("kotlin.RequiresOptIn") != null) {
                    add(marker.toClassName())
                }
            }
        }

        val visited = mutableSetOf<KSType>()

        fun visit(type: KSType) {
            if (!visited.add(type)) {
                return
            }
            when (val declaration = type.declaration) {
                is KSClassDeclaration -> collect(declaration)
                is KSTypeAlias -> visit(declaration.type.resolve())
                is KSTypeParameter -> declaration.bounds.forEach { visit(it.resolve()) }
            }
            type.arguments.forEach { it.type?.resolve()?.let(::visit) }
        }

        collect(this@optInMarkers)
        signature.parameterTypes.filterNotNull().forEach(::visit)
        signature.returnType?.let(::visit)
        signature.typeParameters.forEach { parameter -> parameter.bounds.forEach { visit(it.resolve()) } }
    }

    private fun KSType.isFlow(): Boolean = when (val type = declaration.expandedDeclaration()) {
        is KSClassDeclaration -> type.isOrExtends("kotlinx.coroutines.flow.Flow")
        is KSTypeParameter -> type.bounds.any { it.resolve().isFlow() }
        else -> false
    }

    private fun KSType.hasStructuralEquality(): Boolean {
        val type = declaration.expandedDeclaration() as? KSClassDeclaration ?: return false
        return type.displayName() in structuralKeys || type.classKind == ClassKind.ENUM_CLASS ||
            Modifier.DATA in type.modifiers || Modifier.VALUE in type.modifiers || Modifier.INLINE in type.modifiers
    }
}
