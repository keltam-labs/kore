package com.gucodero.kore

/**
 * Lo que un [KoreModule] necesita de los demás módulos Gradle. **No se escribe a mano:** Kore la genera sobre
 * `<Entrada>Manifest`, en el paquete del [KoreModule], y la lee el [Kore] de la app para validar todo junto.
 *
 * Hoy Kore la genera sin argumentos: solo dice que el módulo corre Kore. Con kore-ktorfit (fase 4) describirá
 * también las instancias de Ktorfit: las que el módulo declara ([ktorfitProvided]) y las que piden sus APIs sin
 * declararlas ([ktorfitRequiredBy] y [ktorfitRequired], en paralelo: la API y la instancia que pide). La instancia
 * por defecto se escribe `""`.
 *
 * Tiene retención binaria para que la app la lea del classpath, ya compilada.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class KoreManifest(
    /** Las instancias de Ktorfit que declara el módulo. */
    val ktorfitProvided: Array<String> = [],
    /** Las APIs que piden una instancia que el módulo no declara; en paralelo con [ktorfitRequired]. */
    val ktorfitRequiredBy: Array<String> = [],
    /** La instancia que pide cada API de [ktorfitRequiredBy], en la misma posición. */
    val ktorfitRequired: Array<String> = [],
)
