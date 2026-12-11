# Módulos de prueba del procesador

Dos módulos Gradle que no se publican: una feature (`:fixtures:feature`, con un `@KoreModule`) y una app
(`:fixtures:app`, con un `@Kore` que la lista). Se configuran como lo haría quien usa Kore, con el procesador en
`kspCommonMainMetadata`, y comprueban en el CI lo que un test JVM del procesador no ve:

- que el código generado en `commonMain` se ve y compila en todos los targets (Android, iOS, Desktop, `js` y
  `wasmJs`);
- que la app lee el manifiesto de la feature desde su dependencia ya compilada, con su `@KtorfitManifest`;
- que el registro de una `@Api` llama a la función que genera Ktorfit: la feature corre también el procesador de
  Ktorfit, y la app declara la instancia que pide su `NotesRemote`;
- que la interfaz `StatusRemoteDS` genera una fábrica de Koin en la feature y usa el cliente HTTP con nombre
  que registra la app. La prueba usa `fakeHttpClient`;
- que Koin resuelve el caso de uso, el repositorio por su interfaz y las fuentes de datos, incluida una anotación
  propia que la app lee de la feature compilada, y respeta los ciclos de vida de `@Single` y `@Factory`;
- que una pantalla con `Stateful<VM>` de `kore-compose` (`HomeScreen`) compila en cada target junto al código
  generado;
- que, al correr, el registro generado crea los ViewModels de los dos módulos y sus intents llegan a cada `@Action`
  y la `@Api` de la feature se crea con la instancia de la app (`WiringTest`, en `commonTest`, que corre en cada target).

La configuración de KSP de cada `build.gradle.kts` es la que documenta el README en «El procesador» y «Ktorfit». El
`karma.config.d` de la app es el ajuste para probar en el navegador un módulo que trae Ktor (ver «Ktorfit»).

`agent-chat-consumer` aporta las fuentes que el script `.github/scripts/check-agent-chat-consumers.sh`
copia a dos apps Desktop. Tras `./gradlew publishToMavenLocal -Pkore.ios=false`, ambas usan el
plugin publicado y registran su propio cliente del modelo. La app automática descubre la pista del chat
y llama a `startKore`. La manual excluye la pista del chat del descubrimiento y llama a `startKoin`
con `koreModules` para los registros de la app y `AgentChatKore().koinModule` para el chat.
El test monta Notas, aprueba un despacho desde el chat y comprueba que el driver solo puede operar
la pantalla de Notas.
