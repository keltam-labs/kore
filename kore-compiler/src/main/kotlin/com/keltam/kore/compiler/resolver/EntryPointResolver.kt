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

/** El punto de entrada validado y la clase donde se declaró. */
internal data class ResolvedEntryPoint(
    val spec: EntryPointSpec,
    val declaration: KSClassDeclaration,
)

/**
 * Busca el único punto de entrada del módulo Gradle: `@Kore` (la app) o `@KoreModule` (una feature). Devuelve null si
 * no hay ninguno o si alguno no valida (y lo reporta).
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
                    message = "Un módulo Gradle tiene un solo punto de entrada " +
                        "(@Kore o @KoreModule), pero hay ${all.size}",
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
                message = "$annotation va sobre una clase concreta, no genérica, " +
                    "con un constructor sin parámetros: se crea con `Clase()`",
                symbol = declaration,
            )
            return null
        }
        val name = declaration.simpleName.asString()
        val visibility = declaration.getVisibility()

        if (!isApp) {
            if (visibility != Visibility.PUBLIC) {
                logger.error(
                    message = "@KoreModule $name debe ser pública: la app la lista en @Kore y usa su koinModule",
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
                message = "@Kore $name debe ser pública o internal",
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
                message = "@Kore lista ${module.canonicalName} más de una vez",
                symbol = declaration,
            )
            valid = false
        }
        if (declaration.toClassName() in listed) {
            logger.error(
                message = "@Kore no puede listarse a sí misma en modules: ahí van los @KoreModule de las features",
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

    /** Una clase concreta, no genérica, que se puede crear con `Clase()`. */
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
