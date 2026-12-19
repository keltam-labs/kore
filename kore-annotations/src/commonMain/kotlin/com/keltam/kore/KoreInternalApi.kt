package com.keltam.kore

/**
 * Marca lo que es público solo para que lo llamen el código que genera Kore, kore-compose y los tests: el enganche
 * del despacho de intents, el arranque del lector de intents, la marca de inicializado del estado, las colas por
 * clave y su módulo Koin. También protege las pistas y manifiestos de los módulos, el decodificador de intents,
 * el ensamblado del spec de navegación y el arranque del puente MCP. El código generado declara el opt-in.
 *
 * Usarlo pide `@OptIn(KoreInternalApi::class)`. No es estable: puede cambiar entre versiones sin aviso.
 */
@RequiresOptIn(
    message = "Es parte del funcionamiento interno de Kore: lo usan el código generado, kore-compose y los tests.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(value = AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class KoreInternalApi
