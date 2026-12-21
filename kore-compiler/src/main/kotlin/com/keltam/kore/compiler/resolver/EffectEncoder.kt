package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames

/** Validate the whole dispatch before emitting any type checks or selecting a static serializer. */
internal fun effectEncoderWarning(
    root: KSClassDeclaration,
    leaves: List<KSClassDeclaration>,
): String? {
    val types = if (Modifier.SEALED in root.modifiers) leaves + root else leaves
    if (types.any { it.findAnnotation(fqn = KoreNames.SERIALIZABLE) == null }) {
        return "[Kore] The UiEffect is missing @Serializable. The driver only publishes its type."
    }
    for (type in types) {
        val reason = when {
            type.typeParameters.isNotEmpty() -> "has type parameters"
            !type.isAccessibleToEncoder() -> "is inaccessible from the generated module"
            Modifier.SEALED in type.modifiers -> continue
            type.classKind == ClassKind.OBJECT -> continue
            type.isConcreteClass() && Modifier.OPEN !in type.modifiers -> continue
            else -> "is not a final class, object or sealed type"
        }
        return "[Kore] UiEffect type ${type.qualifiedName?.asString()} $reason. The driver only publishes its type."
    }
    return null
}

private fun KSClassDeclaration.isAccessibleToEncoder(): Boolean =
    qualifiedName != null && generateSequence<KSDeclaration>(seed = this) { it.parentDeclaration }.all {
        when (it.getVisibility()) {
            Visibility.PUBLIC -> true
            Visibility.INTERNAL -> it.containingFile != null
            else -> false
        }
    }
