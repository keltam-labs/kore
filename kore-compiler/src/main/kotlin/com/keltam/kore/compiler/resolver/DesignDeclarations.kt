package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSDeclarationContainer
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility

internal object DesignDeclarations {
    fun validate(
        files: List<KSFile>,
        report: (KSFile, Int, String) -> Unit,
    ) {
        val declarations = files.asSequence().flatMap { it.designDeclarations() }.toList()
        val classes = declarations.filterIsInstance<KSClassDeclaration>()
        val defaults = classes.filter { it.classKind == ClassKind.OBJECT }.groupBy {
            it.parentDeclaration?.qualifiedName?.asString() ?: it.packageName.asString()
        }

        fun KSDeclaration.report(message: String) {
            val file = containingFile ?: return
            report(file, (location as? FileLocation)?.lineNumber ?: 1, message)
        }

        val components = declarations.filterIsInstance<KSFunctionDeclaration>().filter { function ->
            function.findAnnotation(fqn = "androidx.compose.runtime.Composable") != null &&
                generateSequence<KSDeclaration>(seed = function) { it.parentDeclaration }.all {
                    it.getVisibility() ==
                        Visibility.PUBLIC
                }
        }
        val componentNames = components.map { it.simpleName.asString() }.toSet()
        val colorsClasses = classes.filter {
            it.isColorsDataClass() && it.simpleName.asString().removeSuffix(suffix = "Colors") in componentNames
        }

        for (colors in colorsClasses) {
            val name = colors.simpleName.asString()
            val expected = name.removeSuffix(suffix = "Colors") + "Defaults"
            if (colors.findAnnotation(fqn = "androidx.compose.runtime.Immutable") == null) {
                colors.report(message = "$name requiere @Immutable. Anota la clase de colores del componente.")
            }
            val scope = colors.parentDeclaration?.qualifiedName?.asString() ?: colors.packageName.asString()
            val objectDefaults = defaults[scope].orEmpty().filter { it.simpleName.asString() == expected }
            val factory = objectDefaults
                .asSequence()
                .flatMap { it.declarations }
                .filterIsInstance<KSFunctionDeclaration>()
                .any {
                    val type = it.returnType?.resolve()
                    it.simpleName.asString() == "colors" && type != null && !type.isError &&
                        !type.isMarkedNullable && type.declaration.expandedDeclaration() == colors
                }
            if (!factory) {
                colors.report(
                    message = "$name requiere object $expected con fun colors que devuelva $name. " +
                        "Declara la fábrica de colores del componente.",
                )
            }
        }

        for (component in components) {
            val name = component.simpleName.asString()
            val colorsTypes = component.parameters
                .mapNotNull {
                    (
                        it.type
                            .resolve()
                            .declaration
                            .expandedDeclaration() as? KSClassDeclaration
                    )?.takeIf { type ->
                        type in colorsClasses
                    }
                }.distinct()
            for (colors in colorsTypes) {
                val type = colors.simpleName.asString()
                if (type.removeSuffix(suffix = "Colors") != name) {
                    component.report(
                        message = "$name recibe $type. Usa los colores propios del componente, ${name}Colors.",
                    )
                }
            }
        }
    }
}

internal fun KSDeclarationContainer.designDeclarations(): Sequence<KSDeclaration> =
    declarations.flatMap { declaration ->
        sequenceOf(element = declaration) + (declaration as? KSDeclarationContainer)?.designDeclarations().orEmpty()
    }

private fun KSClassDeclaration.isColorsDataClass(): Boolean = Modifier.DATA in modifiers &&
    simpleName.asString().let { it.length > "Colors".length && it.endsWith(suffix = "Colors") }
