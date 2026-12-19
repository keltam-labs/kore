package com.keltam.kore

/**
 * La marca de que un [KoreModule] corre Kore. **No se escribe a mano:** Kore la genera sobre `<Entrada>Manifest`, en
 * el paquete del [KoreModule], y el [Kore] de la app la busca para comprobar que cada feature que lista es una
 * dependencia y corre el procesador.
 *
 * La clase también puede declarar los clientes HTTP que la app valida entre módulos.
 *
 * Tiene retención binaria para que la app la lea del classpath, ya compilada.
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
@KoreInternalApi
public annotation class KoreManifest
