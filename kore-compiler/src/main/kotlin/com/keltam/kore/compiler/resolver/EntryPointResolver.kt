package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.EntryPointSpec
import com.squareup.kotlinpoet.ksp.toClassName

/** The validated entry point and its declaring class. */
internal data class ResolvedEntryPoint(
    val spec: EntryPointSpec,
    val declaration: KSClassDeclaration,
)

/**
 * Finds the Gradle module's single entry point, either `@Kore` for the app or `@KoreModule` for a feature module.
 * Returns null for an absent or invalid entry point and reports validation errors.
 */
internal object EntryPointResolver {
    fun resolve(
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedEntryPoint? {
        val apps = resolver.getSymbolsWithAnnotation(annotationName = KoreNames.KORE).toList()
        val features = resolver.getSymbolsWithAnnotation(annotationName = KoreNames.KORE_MODULE).toList()
        val all = (apps + features).preferActualDeclarations()
        if (all.size > 1) {
            all.forEach {
                logger.error(
                    message = "A Gradle module has a single entry point " +
                        "(@Kore or @KoreModule), but found ${all.size}",
                    symbol = it,
                )
            }
            return null
        }
        val declaration = all.singleOrNull() ?: return null
        val isApp = declaration in apps
        val annotation = if (isApp) "@Kore" else "@KoreModule"
        if (declaration !is KSClassDeclaration || !isInstantiable(declaration = declaration)) {
            logger.error(
                message = "$annotation must annotate a concrete, non-generic class " +
                    "with a no-argument constructor called as `ClassName()`",
                symbol = declaration,
            )
            return null
        }
        val name = declaration.simpleName.asString()
        val visibility = declaration.getVisibility()

        if (!isApp) {
            if (visibility != Visibility.PUBLIC) {
                logger.error(
                    message = "@KoreModule $name must be public. The app lists it in @Kore and uses its koinModule",
                    symbol = declaration,
                )
                return null
            }
            return ResolvedEntryPoint(
                spec = EntryPointSpec.Feature(entry = declaration.toClassName()),
                declaration = declaration,
            )
        }

        if (visibility != Visibility.PUBLIC && visibility != Visibility.INTERNAL) {
            logger.error(
                message = "@Kore $name must be public or internal",
                symbol = declaration,
            )
            return null
        }
        val listed = (declaration.findAnnotation(fqn = KoreNames.KORE)?.argument(name = "modules") as? List<*>)
            .orEmpty()
            .filterIsInstance<KSType>()
            .mapNotNull { it.declaration as? KSClassDeclaration }
            .map { it.toClassName() }
        var valid = true
        listed.groupBy { it }.filterValues { it.size > 1 }.keys.forEach { module ->
            logger.error(
                message = "@Kore lists ${module.canonicalName} more than once",
                symbol = declaration,
            )
            valid = false
        }
        if (declaration.toClassName() in listed) {
            logger.error(
                message = "@Kore cannot list itself in modules. List the feature modules' @KoreModule classes there",
                symbol = declaration,
            )
            valid = false
        }
        if (!valid) {
            return null
        }
        return ResolvedEntryPoint(
            spec = EntryPointSpec.App(
                entry = declaration.toClassName(),
                isPublic = visibility == Visibility.PUBLIC,
                subModules = listed,
            ),
            declaration = declaration,
        )
    }

    /** A concrete, non-generic class that can be instantiated with `ClassName()`. */
    private fun isInstantiable(declaration: KSClassDeclaration): Boolean {
        if (declaration.classKind != ClassKind.CLASS || declaration.typeParameters.isNotEmpty()) {
            return false
        }
        val notInstantiable = setOf(Modifier.ABSTRACT, Modifier.SEALED, Modifier.INNER)
        if (declaration.modifiers.any { it in notInstantiable }) {
            return false
        }
        val constructors = declaration.getConstructors().toList()
        if (constructors.isEmpty()) {
            return true
        }
        return constructors.any { constructor ->
            constructor.getVisibility().let { it == Visibility.PUBLIC || it == Visibility.INTERNAL } &&
                constructor.parameters.all { it.hasDefault }
        }
    }
}
