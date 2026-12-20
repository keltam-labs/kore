# Ejemplo de escritorio Notes

[English](README.md)

Notes es una app de escritorio con Compose Multiplatform. El CI la compila y la prueba con el código de Kore
de este repositorio. Un `MockEngine` de Ktor atiende las solicitudes en memoria con una demora de 400 ms
para que puedas ver el estado de carga.

Ejecuta estos comandos desde la raíz del repositorio con JDK 21.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:test :samples:desktop:feature:notes:test
```

## Módulos

- **`core:network`** registra dos clientes HTTP con `@HttpClientInstance`. `NotesRemoteDS` usa el cliente
  predeterminado. `StatusRemoteDS` usa el cliente `status` para consultar el estado del servidor y restablecer las notas.
- **`feature:notes`** convierte el DTO de red en `Note` con `@DtoMapper` y envía las notas nuevas en JSON.
  El repositorio usa `@SharedQueue` para procesar las altas y eliminaciones en orden. Las lecturas usan
  `@Concurrent` para que la pantalla pueda consultar las notas durante una escritura.
- **`feature:about`** contiene la pantalla About y su ViewModel, que envía una señal de la app al restablecer las notas.
- **`navigation:routes`** declara las rutas, el grafo de navegación `NotesGraph` y la clave de su shell.
- **`app`** implementa la barra lateral con `@KoreShell` y registra el motor `FakeServer` en Koin.
  El servidor conserva las notas en memoria entre solicitudes HTTP. Las pruebas de la app usan la misma implementación.

El build incluye el plugin `com.keltam.kore` de este repositorio. El plugin agrega dependencias, configura KSP,
usa la ruta de cada proyecto Gradle como id del módulo y genera `koreModules` y `startKore` en el paquete de la app.
Los dos módulos de funcionalidad declaran el módulo de red como dependencia `implementation`. La app depende de ambos
y sus módulos generados incluyen el de red.

## Probar las pantallas

1. Abre **Home** y espera a que aparezca la lista inicial. Agrega una nota, intenta agregarla de nuevo con otras
   mayúsculas y minúsculas y luego borra una nota.
2. Abre **About**, comprueba la cantidad de notas y selecciona **Reset notes**. Vuelve a **Home** para ver la lista inicial.
3. Abre **Help** en **Home** y **Server details** en **About**. Cambia de sección para ver cómo
   `navigate(R) { restoreStack() }` restaura cada pila de navegación.

El guard de navegación de **Server details** comprueba si el servidor responde. Si falla la comprobación, el host
vacía la pila y vuelve a Notes. **Mark as read** devuelve un resultado a la entrada de About en la pila,
que muestra una confirmación.

## Probar el chat

Abre **Chat** en la pantalla Notes. La app elige el cliente al arrancar. Si defines `ANTHROPIC_API_KEY`,
usa el cliente real de `kore-agent`. El servidor de notas corre en memoria con cualquiera de los dos clientes.
Para forzar el modo sin conexión, ejecuta `env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run`.

El cliente sin conexión reconoce tres comandos.

- **Show notes** lee la pantalla con `kore_screen`.
- **Add: Groceries** pide aprobación una vez y muestra el texto que va a guardar. Las notas admiten varias líneas.
- **Clear notes** pide aprobación para cada eliminación y muestra el id y el texto de la nota.

Aprueba una nota nueva y comprueba que aparece en la lista. Repite la prueba con otro texto y rechaza la solicitud.
La segunda nota debe quedar fuera de la lista.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:run --args="--styled-chat"
./gradlew :samples:desktop:app:run --args="--custom-chat"
./gradlew :samples:desktop:app:run --args="--voice"
```

El chat predeterminado usa `AgentChat` con una configuración explícita. El chat con estilo usa `AgentChatScaffold`
con colores y encabezado propios. El chat personalizado observa `AgentChatViewModel` y dibuja su propia interfaz de texto.
Las tres variantes compilan con la app.

`--voice` activa Whisper en las variantes que usan los controles de Kore. El reconocimiento de voz usa el idioma
predeterminado de Kore (`en`). La primera vez que activas el dictado o el modo voz, el backend prepara el modelo
y lo guarda en caché.

## Pruebas

Las pruebas unitarias de Notes simulan el repositorio con Mokkery. `NotesScreenTest` escribe y guarda una nota
con la pantalla y el ViewModel reales y un repositorio simulado. `NotesRepositoryIntegrationTest` comprueba la
solicitud POST y el mapeo de errores con la fuente de datos remota generada y `fakeHttpClient`.

Las pruebas de la app registran el servidor simulado y el cliente de chat sin conexión con la voz desactivada.

```kotlin
startKore {
    modules(
        serverModule(server = server),
        notesChatModule(
            llm = FakeNotesLlm(),
            config = AgentChatConfig(voiceEnabled = false),
        ),
    )
}
```

Las pruebas controlan cuándo termina el restablecimiento para comprobar que Notes se recarga aunque el usuario
vuelva antes. También cubren cargas correctas y fallidas, consultas del chat y cambios aprobados y rechazados.
Un serializador local expone al driver la variante del recurso, los datos y el mensaje de error de `NotesUiState`.
