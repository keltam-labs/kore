# Módulos de prueba del procesador

Dos módulos Gradle que no se publican: una feature (`:fixtures:feature`, con un `@KoreModule`) y una app
(`:fixtures:app`, con un `@Kore` que la lista). Se configuran como lo haría quien usa Kore, con el procesador en
`kspCommonMainMetadata`, y comprueban en el CI lo que un test JVM del procesador no ve:

- que el código generado en `commonMain` se ve y compila en todos los targets (Android, iOS, Desktop, `js` y
  `wasmJs`);
- que la app lee el manifiesto compilado de la feature y valida sus requisitos de clientes HTTP;
- que `NotesRemoteDS` usa el cliente por defecto de la app y convierte el DTO al modelo de la feature
  con `@DtoMapper`, y que `StatusRemoteDS` usa el cliente con nombre. Ambas pruebas usan `fakeHttpClient`;
- que Koin resuelve el caso de uso, el repositorio por su interfaz y las fuentes de datos, incluida una anotación
  propia que la app lee de la feature compilada, y respeta los ciclos de vida de `@Single` y `@Factory`;
- que una pantalla con `Stateful<VM>` de `kore-compose` (`HomeScreen`) compila en cada target junto al código
  generado;
- que, al correr, el registro generado crea los ViewModels de los dos módulos y sus intents llegan a cada `@Action` (`WiringTest`, en `commonTest`, que corre en cada target).

La convención `kore.kmp-fixture` comparte los targets, las fuentes generadas y las dependencias entre tareas.
Cada módulo aplica KSP y declara el procesador en `kspCommonMainMetadata`. El
`karma.config.d` de la app es el ajuste para probar en el navegador un módulo que trae Ktor (ver «Fuentes de datos remotas»).

`agent-chat-consumer` aporta las fuentes que el script `.github/scripts/check-agent-chat-consumers.sh`
copia a dos apps Desktop. Tras `./gradlew publishToMavenLocal -Pkore.ios=false`, ambas usan el
plugin publicado y registran su propio cliente del modelo. La app automática descubre la pista del chat
y llama a `startKore`. La manual excluye la pista del chat del descubrimiento y llama a `startKoin`
con `koreModules` para los registros de la app y `AgentChatKore().koinModule` para el chat.
El test monta Notas, aprueba un despacho desde el chat y comprueba que el driver solo puede operar
la pantalla de Notas.
