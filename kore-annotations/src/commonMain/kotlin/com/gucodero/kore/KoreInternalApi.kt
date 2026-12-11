package com.gucodero.kore

/**
 * Marca lo que es público solo para que lo llamen el código que genera Kore, kore-compose y los tests: el enganche
 * del despacho de intents, el arranque del lector de intents, la marca de inicializado del estado, las colas por
 * clave y su módulo Koin. Una pantalla o un ViewModel no lo necesitan, y llamarlo a mano rompe lo que Kore
 * conecta solo (por ejemplo, arrancar un segundo lector de intents).
 *
 * Usarlo pide `@OptIn(KoreInternalApi::class)`. No es estable: puede cambiar entre versiones sin aviso.
 */
@RequiresOptIn(
    message = "Es parte del funcionamiento interno de Kore: lo usan el código generado, kore-compose y los tests.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class KoreInternalApi
