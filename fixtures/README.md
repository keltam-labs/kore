# Módulos de prueba del procesador

Dos módulos Gradle que no se publican: una feature (`:fixtures:feature`, con un `@KoreModule`) y una app
(`:fixtures:app`, con un `@Kore` que la lista). Se configuran como lo haría quien usa Kore, con el procesador en
`kspCommonMainMetadata`, y comprueban en el CI lo que un test JVM del procesador no ve:

- que el código generado en `commonMain` se ve y compila en todos los targets (Android, iOS, Desktop, `js` y
  `wasmJs`);
- que la app lee el manifiesto de la feature desde su dependencia ya compilada;
- que una pantalla con `Stateful<VM>` de `kore-compose` (`HomeScreen`) compila en cada target junto al código
  generado;
- que, al correr, el registro generado crea los ViewModels de los dos módulos y sus intents llegan a cada `@Action`
  (`WiringTest`, en `commonTest`, que corre en cada target).

La configuración de KSP de cada `build.gradle.kts` es la que documenta el README en «Usar Kore».
