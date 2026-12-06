package com.gucodero.kore

/**
 * La marca de que un [KoreModule] corre Kore. **No se escribe a mano:** Kore la genera sobre `<Entrada>Manifest`, en
 * el paquete del [KoreModule], y el [Kore] de la app la busca para comprobar que cada feature que lista es una
 * dependencia y corre el procesador.
 *
 * La misma clase puede llevar lo que otros artefactos de Kore necesitan validar entre módulos: con `kore-ktorfit`,
 * sus instancias de Ktorfit (`@KtorfitManifest`).
 *
 * Tiene retención binaria para que la app la lea del classpath, ya compilada.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class KoreManifest
