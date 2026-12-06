package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.ActionSpec
import com.gucodero.kore.compiler.model.InjectedParamSpec
import com.gucodero.kore.compiler.model.IntentCoverage
import com.gucodero.kore.compiler.model.IntentNode
import com.gucodero.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.ksp.toClassName

/** Un `@KoreModel` validado y los archivos de los que sale su código: el del ViewModel y los de su intent. */
internal data class ResolvedViewModel(val spec: ViewModelSpec, val files: List<KSFile>)

/**
 * Valida un `@KoreModel` y lo lleva a [ViewModelSpec]. Reporta cada problema contra su símbolo y devuelve null si hubo
 * alguno, para que quien lo escribe vea todos en una compilación.
 */
internal object ViewModelResolver {

    fun resolve(declaration: KSClassDeclaration, logger: TrackingLogger): ResolvedViewModel? {
        val name = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString()
        if (declaration.classKind != ClassKind.CLASS || Modifier.ABSTRACT in declaration.modifiers || Modifier.SEALED in declaration.modifiers) {
            logger.error("@KoreModel $name debe ser una clase concreta", declaration)
            return null
        }
        if (declaration.typeParameters.isNotEmpty() || Modifier.INNER in declaration.modifiers) {
            logger.error("@KoreModel $name no puede ser genérica ni inner: Koin la crea con su constructor", declaration)
            return null
        }
        if (!declaration.isVisibleInModule()) {
            logger.error("@KoreModel $name debe ser pública o internal: la crea el módulo de Koin generado", declaration)
            return null
        }
        if (declaration.hasAnnotationNamed(KoreNames.KOIN_VIEW_MODEL_SHORT_NAME)) {
            logger.error("$name tiene @KoreModel y @KoinViewModel: quedaría registrado dos veces en Koin. Quita @KoinViewModel", declaration)
            return null
        }

        val koreViewModel = declaration.getAllSuperTypes()
            .firstOrNull { it.declaration.qualifiedName?.asString() == KoreNames.KORE_VIEW_MODEL }
        if (koreViewModel == null) {
            logger.error("@KoreModel $name debe extender KoreViewModel", declaration)
            return null
        }
        val intentDeclaration = koreViewModel.arguments.getOrNull(1)?.type?.resolve()?.declaration as? KSClassDeclaration
        if (intentDeclaration == null) {
            logger.error("No se pudo leer el intent (el segundo tipo de KoreViewModel) de $name", declaration)
            return null
        }
        if (Modifier.SEALED !in intentDeclaration.modifiers) {
            logger.error("El intent ${intentDeclaration.qualifiedName?.asString()} de $name debe ser sealed", declaration)
            return null
        }

        val constructor = declaration.primaryConstructor
        if (constructor == null) {
            logger.error("@KoreModel $name necesita un constructor primario: con él lo crea Koin", declaration)
            return null
        }
        var valid = true
        if (!constructor.isVisibleInModule()) {
            logger.error("El constructor de @KoreModel $name debe ser público o internal: lo llama el módulo de Koin generado", constructor)
            valid = false
        }

        val intentFiles = mutableListOf<KSFile>()
        val intentTree = intentNode(intentDeclaration, intentFiles)

        val actionFunctions = declaration.getDeclaredFunctions()
            .filter { it.findAnnotation(KoreNames.ACTION) != null }
            .toList()
        val resolvedActions = actionFunctions.map { function -> resolveAction(function, intentDeclaration, logger) }
        if (resolvedActions.any { it == null }) valid = false
        val actions = resolvedActions.filterNotNull().flatten()

        actions.groupBy { it.first.intent }.filterValues { it.size > 1 }.forEach { (intent, duplicates) ->
            duplicates.forEach { (_, function) ->
                logger.error("El intent ${intent.canonicalName} tiene más de una @Action en $name", function)
            }
            valid = false
        }

        // Cuenta el intent de toda @Action, aunque la función tenga otro error: si no, a ese error se le sumaría un
        // «falta la @Action» del mismo intent.
        val annotatedIntents = actionFunctions
            .flatMap { it.actionIntents() }
            .map { it.toClassName().canonicalName }
            .toSet()
        val coverage = IntentCoverage.of(intentTree, annotatedIntents)
        coverage.uncovered.forEach { intent ->
            logger.error("Falta la @Action del intent $intent en $name", declaration)
            valid = false
        }
        coverage.redundant.forEach { intent ->
            val function = actions.firstOrNull { it.first.intent.canonicalName == intent }?.second
            logger.error("La @Action de $intent nunca se llamaría: ya la atiende la @Action de un sealed que lo contiene", function ?: declaration)
            valid = false
        }
        if (!valid) return null

        val order = intentTree.preOrder()
        return ResolvedViewModel(
            spec = ViewModelSpec(
                viewModel = declaration.toClassName(),
                intent = intentDeclaration.toClassName(),
                actions = actions.map { it.first }.sortedBy { order.indexOf(it.intent.canonicalName) },
                constructorParams = constructor.parameters.filterNot { it.hasDefault }.map(::injectedParam),
            ),
            files = (listOfNotNull(declaration.containingFile) + intentFiles).distinct(),
        )
    }

    /** Los intents que nombra la `@Action` de [this]: uno o varios (`vararg`). */
    private fun KSFunctionDeclaration.actionIntents(): List<KSClassDeclaration> {
        val value = findAnnotation(KoreNames.ACTION)?.argument("intents")
        val types = (value as? List<*>) ?: listOfNotNull(value)
        return types.mapNotNull { (it as? KSType)?.declaration as? KSClassDeclaration }
    }

    /** Una `@Action` da una [ActionSpec] por cada intent que nombra. */
    private fun resolveAction(
        function: KSFunctionDeclaration,
        intentDeclaration: KSClassDeclaration,
        logger: TrackingLogger,
    ): List<Pair<ActionSpec, KSFunctionDeclaration>>? {
        val name = function.simpleName.asString()
        var valid = true
        if (function.getVisibility() != Visibility.PUBLIC) {
            logger.error("La @Action $name debe ser pública (ni internal ni private): la llama el código generado", function)
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error("La @Action $name no puede ser de extensión ni genérica", function)
            valid = false
        }

        val actionIntents = function.actionIntents()
        if (actionIntents.isEmpty()) {
            logger.error("La @Action $name no nombra ningún intent", function)
            return null
        }
        val rootName = intentDeclaration.qualifiedName?.asString()
        actionIntents.forEach { actionIntent ->
            if (!actionIntent.isOrExtends(rootName)) {
                logger.error("${actionIntent.qualifiedName?.asString()} en la @Action $name no es un intent de $rootName", function)
                valid = false
            }
        }

        val parameters = function.parameters
        if (parameters.size > 1) {
            logger.error("La @Action $name recibe el intent o nada, pero tiene ${parameters.size} parámetros", function)
            valid = false
        }
        parameters.singleOrNull()?.let { parameter ->
            val type = parameter.type.resolve()
            val typeName = type.declaration.qualifiedName?.asString()
            // El código generado pasa el intent con el tipo de la rama del `when`: el parámetro tiene que ser ese
            // tipo, o un supertipo común si la @Action nombra varios.
            if (type.isMarkedNullable || !actionIntents.all { it.isOrExtends(typeName) }) {
                val expected = actionIntents.singleOrNull()?.qualifiedName?.asString()
                    ?: "un supertipo común de ${actionIntents.joinToString { it.simpleName.asString() }}"
                logger.error("El parámetro de la @Action $name debe ser $expected", function)
                valid = false
            }
        }

        if (!valid) return null
        return actionIntents.map { actionIntent ->
            ActionSpec(intent = actionIntent.toClassName(), functionName = name, takesIntent = parameters.size == 1) to function
        }
    }

    private fun KSClassDeclaration.isOrExtends(qualifiedName: String?): Boolean =
        this.qualifiedName?.asString() == qualifiedName ||
            getAllSuperTypes().any { it.declaration.qualifiedName?.asString() == qualifiedName }

    private fun com.google.devtools.ksp.symbol.KSDeclaration.isVisibleInModule(): Boolean =
        getVisibility().let { it == Visibility.PUBLIC || it == Visibility.INTERNAL }

    /**
     * Un parámetro del constructor que se pide a Koin, con el qualifier de su `@Named` si lo tiene. Los que tienen
     * valor por defecto no llegan aquí: suelen ser costuras para tests que Koin no conoce, y el código generado pasa
     * los argumentos por nombre, así que omitirlos deja su valor por defecto.
     */
    private fun injectedParam(parameter: KSValueParameter): InjectedParamSpec {
        val named = parameter.annotations.firstOrNull { it.shortName.asString() == KoreNames.NAMED_SHORT_NAME }
        val qualifier = (named?.argument("value") ?: named?.arguments?.firstOrNull()?.value) as? String
        return InjectedParamSpec(
            name = parameter.name!!.asString(),
            qualifier = qualifier?.takeIf { it.isNotBlank() },
            nullable = parameter.type.resolve().isMarkedNullable,
        )
    }

    /** La jerarquía sealed del intent; anota los archivos donde vive cada subtipo. */
    private fun intentNode(declaration: KSClassDeclaration, files: MutableList<KSFile>): IntentNode {
        declaration.containingFile?.let { if (it !in files) files += it }
        val children = if (Modifier.SEALED in declaration.modifiers) {
            declaration.getSealedSubclasses().map { intentNode(it, files) }.toList()
        } else {
            emptyList()
        }
        return IntentNode(name = declaration.toClassName().canonicalName, children = children)
    }
}
