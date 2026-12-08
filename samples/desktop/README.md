# Notas, la app de ejemplo

Una app de escritorio en Compose Multiplatform que compila y se prueba en el CI con el código de Kore de este
repositorio. Usa un `MockEngine` de Ktor que responde en memoria con una demora de 400 ms para mostrar la carga.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:test :samples:desktop:feature:notes:test
```

- **`core:network`** registra el `HttpClient`, las dos instancias de Ktorfit y la API de estado.
- **`feature:notes`** contiene el dominio, los datos y la pantalla de notas, con sus pruebas.
- **`feature:about`** contiene la pantalla «Acerca de» y su ViewModel, que publica la señal al terminar el reinicio.
- **`navigation:routes`** declara las rutas, el grafo `NotesGraph` y la clave de su Shell.
- **`app`** implementa con `@KoreShell` el menú lateral y aporta el motor de `FakeServer` a Koin.
  «Inicio» y «Acerca de» usan `navigate(R) { restoreStack() }`. Abre «Ayuda» en Inicio y
  «Detalles del servidor» en Acerca de para comprobar cómo se restaura cada pila al cambiar de sección.

El plugin `com.gucodero.kore`, incluido desde el repositorio, agrega las dependencias y configura KSP. Usa la ruta
Gradle de cada proyecto como id y genera `koreModules` y `startKore` en el paquete de la app. Las features declaran la red con
`implementation`. La app depende de las dos features y sus módulos generados incluyen el de red. Las pruebas de
la app llaman a `startKore { modules(serverModule(server)) }` con el servidor de mentira y controlan la respuesta del reinicio para probar que Notas
recarga aun si se vuelve antes de que termine.

En «Acerca de», el guard de «Detalles del servidor» comprueba que el servidor responda. Si falla,
el host vuelve a Notas con la pila limpia. «Marcar como leído» vuelve a «Acerca de» y entrega un
intent de resultado que muestra la confirmación en esa entrada.

## Probar el agente

Con `ANTHROPIC_API_KEY` presente en el entorno, ejecuta:

```bash
./gradlew :samples:desktop:app:runAgent
```

La muestra abre Notas, pide al agente crear «Compras» e imprime la conversación en la terminal.
Comprueba que «Compras» aparece en la ventana. El servidor de notas sigue siendo local y simulado.
