package com.gucodero.kore.ktorfit

/**
 * Las instancias de Ktorfit de una feature. **No se escribe a mano:** Kore la genera, junto a `@KoreManifest`, sobre
 * `<Entrada>Manifest` de cada `@KoreModule` que declara [KtorfitInstance] o [Api], y el `@Kore` de la app la lee para
 * validar todo junto: que ningún nombre se repita entre módulos y que cada [Api] encuentre su instancia.
 *
 * [provided] son las instancias que la feature declara; [requiredBy] y [required], en paralelo, las [Api] que piden
 * una instancia que la feature no declara y la instancia que pide cada una. La instancia por defecto se escribe `""`.
 *
 * Tiene retención binaria para que la app la lea del classpath, ya compilada.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class KtorfitManifest(
    /** Las instancias que declara la feature. */
    val provided: Array<String> = [],
    /** Las [Api] (su nombre calificado) que piden una instancia que la feature no declara. */
    val requiredBy: Array<String> = [],
    /** La instancia que pide cada [Api] de [requiredBy], en la misma posición. */
    val required: Array<String> = [],
)
