package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSNode

/** La anotación [fqn] de este símbolo, o null. Compara por nombre calificado, no solo por nombre corto. */
internal fun KSAnnotated.findAnnotation(fqn: String): KSAnnotation? {
    val shortName = fqn.substringAfterLast('.')
    return annotations.firstOrNull { annotation ->
        annotation.shortName.asString() == shortName &&
            annotation.annotationType.resolve().declaration.qualifiedName?.asString() == fqn
    }
}

/** Si tiene alguna anotación con ese nombre corto (para las de otras librerías, como Koin). */
internal fun KSAnnotated.hasAnnotationNamed(shortName: String): Boolean =
    annotations.any { it.shortName.asString() == shortName }

internal fun KSAnnotation.argument(name: String): Any? =
    arguments.firstOrNull { it.name?.asString() == name }?.value

/**
 * Un [KSPLogger] que recuerda si se reportó algún error. Los resolutores reportan todos los errores de una vez, contra
 * el símbolo exacto, y el procesador no genera nada si hubo alguno.
 */
internal class TrackingLogger(private val delegate: KSPLogger) : KSPLogger by delegate {
    var hasErrors: Boolean = false
        private set

    override fun error(message: String, symbol: KSNode?) {
        hasErrors = true
        delegate.error("[Kore] $message", symbol)
    }
}
