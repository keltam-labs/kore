# Ejemplo de escritorio Notes

[English](README.md)

Notes es una app de escritorio hecha con Compose Multiplatform. En CI, las pruebas compilan y ejecutan
la app con el código de Kore de este repositorio. Un `MockEngine` de Ktor atiende las solicitudes HTTP
en memoria y demora cada respuesta 400 ms para que puedas ver el estado de carga.

Usa JDK 21 y ejecuta estos comandos desde la raíz del repositorio.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:test :samples:desktop:feature:notes:test
```

## Módulos

- **`core:network`** registra dos clientes HTTP con `@HttpClientInstance`. `NotesRemoteDS` usa el cliente
  predeterminado. `StatusRemoteDS` usa el cliente `status` para consultar el estado del servidor y restablecer las notas.
- **`feature:notes`** convierte el DTO de red en un objeto `Note` con `@DtoMapper` y envía las notas nuevas
  en JSON. El repositorio usa `@SharedQueue` para agregar y eliminar notas en orden. Gracias a `@Concurrent`,
  la pantalla puede consultar las notas mientras el repositorio guarda los cambios.
- **`feature:about`** contiene la pantalla About y su ViewModel, que envía una señal de la app
  cuando termina de restablecer las notas.
- **`navigation:routes`** declara las rutas, el grafo de navegación `NotesGraph` y la clave de su shell.
- **`app`** implementa la barra lateral con `@KoreShell` y registra en Koin el motor HTTP de `FakeServer`.
  El servidor conserva las notas en memoria entre solicitudes. Las pruebas de la app usan el mismo servidor simulado.

El ejemplo usa el complemento `com.keltam.kore` de este repositorio. El complemento agrega dependencias,
configura KSP y usa la ruta de cada proyecto de Gradle como identificador del módulo. En el paquete
de la app, el complemento genera `startKore` y KSP genera `koreModules`.

Ambas features declaran `core:network` como dependencia `implementation`. Como la app depende de las dos,
Kore descubre el módulo de red sin que tengas que declararlo como dependencia directa de la app.

## Probar las pantallas

1. En **Home**, espera a que cargue la lista. Agrega una nota e intenta repetirla cambiando solo
   las mayúsculas y minúsculas. Notes debe avisarte que la nota está duplicada. Luego borra una nota.
2. En **About**, revisa la cantidad de notas y selecciona **Reset notes**. Vuelve a **Home** para ver la lista inicial.
3. Abre **Help** desde **Home**. Luego ve a **About** y abre **Server details**. Alterna entre las dos
   secciones. Cada una recupera su pila de navegación porque la barra lateral llama a
   `navigate(route = …) { restoreStack() }`.

El guard de navegación comprueba si el servidor responde antes de abrir **Server details**. Si falla
la consulta, el host vacía la pila y vuelve a Notes. Si la pantalla se abre, selecciona **Mark as read**
para devolver un resultado a la entrada de **About** en la pila. Verás una confirmación en **About**.

## Probar el chat

Abre **Chat** en la pantalla Notes. Al iniciar, la app usa `ClaudeClient` de `kore-agent` si
`ANTHROPIC_API_KEY` contiene algún carácter que no sea un espacio en blanco. En caso contrario,
usa `FakeNotesLlm`, el cliente sin conexión. Con ambos clientes, el servidor de notas funciona en memoria.
Para probar los comandos sin conexión aunque tengas una clave configurada, ejecuta
`env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run`.

El cliente sin conexión consulta la pantalla con `kore_screen` al recibir cualquiera de estos comandos.

- **Show notes** muestra todas las notas cargadas, incluidas las que oculta el filtro de la pantalla.
- **Add: Groceries** te muestra el texto que va a guardar y te pide que lo apruebes una sola vez.
  Puedes escribir varias líneas, hasta un total de 500 caracteres.
- **Clear notes** te muestra el identificador y el texto de cada nota y te pide que apruebes cada eliminación por separado.

Aprueba la creación de una nota y comprueba que aparezca en la lista. Repite la prueba con otro texto
y rechaza la solicitud. De las dos notas, solo debe aparecer la primera.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:run --args="--styled-chat"
./gradlew :samples:desktop:app:run --args="--custom-chat"
./gradlew :samples:desktop:app:run --args="--voice"
```

La app compila las tres variantes del chat. Por defecto, pasa una configuración explícita a `AgentChat`.
Con `--styled-chat`, usa `AgentChatScaffold` con colores y encabezado propios. Con `--custom-chat`,
observa el estado de `AgentChatViewModel` y muestra una interfaz de texto propia.

Usa `--voice` con el chat predeterminado o con `--styled-chat` para activar Whisper. Ambas variantes
usan el idioma predeterminado de Kore (`en`). La primera vez que usas el dictado o el modo de voz,
Whisper prepara el modelo y lo guarda en caché. La descarga inicial requiere acceso a internet
aunque uses el cliente de chat sin conexión.

## Pruebas

Las pruebas unitarias de Notes simulan el repositorio con Mokkery. `NotesScreenTest` escribe y guarda
una nota con la pantalla y el ViewModel reales y un repositorio simulado.
`NotesRepositoryIntegrationTest` usa la fuente de datos remota que genera Kore y `fakeHttpClient`
para comprobar la solicitud POST y la conversión de errores.

Las pruebas de la app registran en Koin el servidor simulado y el cliente de chat sin conexión,
y desactivan la entrada de voz.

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

Las pruebas controlan cuándo termina el restablecimiento de las notas para comprobar que la lista
se actualice aunque el usuario vuelva a **Home** antes de que termine la operación. También cubren
cargas correctas y fallidas, consultas del chat y cambios que el usuario aprueba o rechaza.
El serializador `NotesResourceSerializer` permite al driver leer la variante del recurso, los datos
y el mensaje de error de `NotesUiState`.
