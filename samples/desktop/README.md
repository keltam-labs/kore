# Notas, la app de ejemplo

Una app de escritorio en Compose Multiplatform que compila y se prueba en el CI con el código de Kore de este
repositorio. Usa un `MockEngine` de Ktor que responde en memoria con una demora de 400 ms para mostrar la carga.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:test :samples:desktop:feature:notes:test
```

- **`core:network`** registra dos clientes con `@HttpClientInstance`. `NotesRemoteDS` usa el de
  defecto, y `StatusRemoteDS` usa el cliente `status` para consultar el estado y reiniciar las notas.
- **`feature:notes`** convierte el DTO de red a `Note` con `@DtoMapper` y envía el alta como JSON.
  `NotesScreenTest` escribe y guarda una nota con la pantalla y el ViewModel reales y un mock del repositorio.
  `NotesRepositoryIntegrationTest` verifica el POST y la traducción de errores con la fuente generada y `fakeHttpClient`.
  El repositorio comparte una cola para altas y bajas con `@SharedQueue`; la lectura usa `@Concurrent`
  para poder consultar la lista mientras una escritura está en curso.
- **`feature:about`** contiene la pantalla «Acerca de» y su ViewModel, que publica la señal al terminar el reinicio.
- **`navigation:routes`** declara las rutas, el grafo `NotesGraph` y la clave de su Shell.
- **`app`** implementa con `@KoreShell` el menú lateral y aporta el motor de `FakeServer` a Koin.
  El servidor mantiene las notas entre peticiones HTTP de la app y también sirve a las pruebas de la app.
  Las pruebas unitarias de Notas usan Mokkery para sustituir la interfaz del repositorio.
  «Inicio» y «Acerca de» usan `navigate(R) { restoreStack() }`. Abre «Ayuda» en Inicio y
  «Detalles del servidor» en Acerca de para comprobar cómo se restaura cada pila al cambiar de sección.

El plugin `com.keltam.kore`, incluido desde el repositorio, agrega las dependencias y configura KSP. Usa la ruta
Gradle de cada proyecto como id y genera `koreModules` y `startKore` en el paquete de la app. Las features declaran la red con
`implementation`. La app depende de las dos features y sus módulos generados incluyen el de red. Las pruebas de
la app registran el servidor de mentira y el cliente falso del chat con la voz desactivada.

```kotlin
startKore {
    modules(serverModule(server), notesChatModule(FakeNotesLlm(), AgentChatConfig(voiceEnabled = false)))
}
```

Las pruebas controlan la respuesta del reinicio para comprobar que Notas recarga aun si se vuelve
antes de que termine.

En «Acerca de», el guard de «Detalles del servidor» comprueba que el servidor responda. Si falla,
el host vuelve a Notas con la pila limpia. «Marcar como leído» vuelve a «Acerca de» y entrega un
intent de resultado que muestra la confirmación en esa entrada.

## Probar Notas y Estado

En «Inicio», verifica que carga la lista inicial. Agrega una nota, intenta repetirla con otra capitalización
y borra una nota. Abre «Acerca de», comprueba el contador del servidor y elige «Reiniciar las notas».
Vuelve a «Inicio» para comprobar que se restaura la lista inicial. Los dos clientes usan el servidor simulado.

## Probar el chat

Ejecuta la muestra con JDK 21. Abre «Chat» sobre Notas. La app elige su cliente al arrancar.
Sin `ANTHROPIC_API_KEY`, el cliente falso responde a estos mensajes:

- «Consulta las notas» lee la pantalla con `kore_screen`.
- «Añade: Compras» pide una sola confirmación y muestra el texto que se guardará.
- «Limpia las notas» pide confirmar el borrado de cada nota y muestra su identificador y texto.

Aprueba el guardado de una nota y comprueba que aparece en la lista. Repite con otro texto
y rechaza el guardado. La segunda nota debe quedar fuera de la lista. Puedes guardar notas de
varias líneas. Usa `env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run` para forzar
el modo sin red. Con la variable definida en el entorno, la misma tarea usa el cliente real de
`kore-agent`. El servidor de Notas es simulado en ambos casos.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:run --args="--styled-chat"
./gradlew :samples:desktop:app:run --args="--custom-chat"
./gradlew :samples:desktop:app:run --args="--voice"
```

La primera variante monta `AgentChat` con configuración explícita. La segunda usa
`AgentChatScaffold` con colores y cabecera propios. La tercera observa `AgentChatViewModel`
y dibuja su propia interfaz de texto. Los tres ejemplos se compilan con la app.
`--voice` habilita Whisper en las variantes con controles de Kore. Al iniciar el dictado o el
modo voz por primera vez, el backend prepara el modelo y lo guarda en caché.

Las pruebas de la app cubren estado cargado, error de carga, consulta y operaciones aprobadas o
rechazadas con el cliente falso. `NotesUiState` publica la variante del recurso, los datos y
el mensaje de error mediante un serializer local.
