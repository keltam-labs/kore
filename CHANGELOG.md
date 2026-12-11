# Changelog

Los cambios de cada versión de Kore. El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y
las versiones, [Semantic Versioning](https://semver.org/lang/es/). Mientras la versión sea `0.x`, una versión menor
puede romper la API.

## [Sin publicar]

## [0.9.0] - 2026-12-11

### Añadido

- `kore-networking` incorpora `NetworkOutput`, `NetworkError`, `safeApiCall`, `NetworkErrorMapper` y
  `@HttpClientInstance` para llamadas HTTP con Ktor y registro de clientes en Koin.
- `networking()` en el plugin agrega `kore-networking`.
- `@RemoteDS` en interfaces genera implementaciones HTTP con Ktor y sus fábricas en Koin.
- `@Get`, `@Post`, `@Put`, `@Patch`, `@Delete`, `@Path`, `@Query`, `@Header`,
  `@Headers`, `@Body` y `@Url` declaran el contrato HTTP.
- `@DtoMapper` convierte las respuestas y prepara los cuerpos HTTP en el código generado.
- `fakeHttpClient` en `kore-test` simula peticiones con `MockEngine` y configura la conversión JSON.
- `kore-output` ofrece resultados tipados con `Output<T, E>` y sus extensiones. El plugin lo instala en todas las
  capas salvo Navigation.
- `kore-sync` ofrece colas por clave para el código generado y registra una instancia en Koin.
- `@Concurrent`, `@QueueKey` y `@SharedQueue` configuran las colas de los repositorios.
- Guías de Resultado, Coordinación y Red. Los pasos de red
  y multimódulo del tutorial usan la generación HTTP y resultados tipados.

### Cambiado

- Las funciones `suspend` de la interfaz de un `@Repository` corren en cola por defecto.
  Las que devuelven `Flow` o un subtipo pasan directo. Usa `@Concurrent` para conservar la ejecución concurrente.
- El Kore spec usa el esquema v3 y publica el cliente HTTP en `apis[].client`.
- La CLI 0.9.0 genera proyectos para Kore 0.9.0 o posterior y usa 0.9.0 por defecto.
- `kore init` configura un cliente Ktor con `@HttpClientInstance`. `kore new api` genera una interfaz
  `@RemoteDS`, su modelo de dominio, el DTO, el mapper y una prueba con `fakeHttpClient`.
- La muestra Desktop usa clientes HTTP por defecto y con nombre, resultados tipados y cuerpos JSON.
  El repositorio de Notas encola altas y bajas y permite lecturas concurrentes.

### Eliminado

- El módulo `kore-ktorfit`, la opción `ktorfit()` y las anotaciones `@Api`, `@KtorfitInstance` y
  `@KtorfitManifest`, el procesador de Ktorfit y la interfaz intermedia de API.

### Migrar desde 0.8.x

Actualiza juntos el plugin, el procesador y los artefactos de Kore. Usa la CLI 0.9.0
con proyectos en Kore 0.9.0 y conserva la CLI 0.8.x para proyectos en esa serie.

| En 0.8.x | En 0.9.0 |
|---|---|
| `kore { ktorfit() }` y el procesador de Ktorfit | `kore { networking() }`. Retira las dependencias directas de Ktorfit y su procesador. |
| `@KtorfitInstance fun notesKtorfit(): Ktorfit` | `@HttpClientInstance fun notesClient(): HttpClient` |
| `@KtorfitInstance(name = "status")` y `@Api(ktorfit = "status")` | `@HttpClientInstance("status")` y `@RemoteDS(client = "status")`. Omite el nombre para el cliente por defecto. |
| `schemaVersion: 2` y `apis[].ktorfit` | `schemaVersion: 3` y `apis[].client`. La cadena vacía identifica el cliente por defecto. |

Conserva los motores y plugins del cliente. Configura la URL base en `defaultRequest`
e instala `ContentNegotiation` con `json()`. Para HTTP, reúne la interfaz de Ktorfit y su
adaptador en una interfaz `@RemoteDS`. Conserva la clase `@RemoteDS` si implementa un SDK
o un protocolo propio.

En 0.8.x, `NotesApi` recibe y devuelve DTO y el adaptador los convierte:

```kotlin
@Api
interface NotesApi {
    @POST("notes")
    suspend fun add(@Body draft: DraftNoteDto): NoteDto
}

@RemoteDS
class NotesRemoteDS(private val api: NotesApi) {
    suspend fun add(draft: DraftNote): Note =
        api.add(DraftNoteDto(draft.text)).let { Note(it.id, it.text) }
}
```

En 0.9.0, importa las anotaciones HTTP de `com.gucodero.kore.networking`, conserva
`@Serializable` en los DTO y declara las conversiones con `@DtoMapper`:

```kotlin
@RemoteDS
interface NotesRemoteDS {
    @Post("notes")
    suspend fun add(@Body draft: DraftNote): NetworkOutput<Note>
}

@DtoMapper
fun DraftNote.toDraftNoteDto(): DraftNoteDto = DraftNoteDto(text)

@DtoMapper
fun NoteDto.toNote(): Note = Note(id, text)
```

Inyecta la interfaz en el repositorio. Donde capturas excepciones HTTP, trata el
resultado tipado. Por ejemplo, usa `remote.add(draft).mapFailure { NotesError.Unavailable }`
en el repositorio y `onFailure { … }` en el ViewModel. La cancelación se sigue propagando.

Las funciones `suspend` de un repositorio corren en cola por defecto, salvo las que
devuelven `Flow` o un subtipo. Para conservar la ejecución simultánea, aplica
`@Concurrent` a la función encolable o a la clase. Revisa las operaciones que mantienen
ocupado el turno y las que vuelven a entrar en la misma cola.

## [0.8.1] - 2026-12-08

### Corregido

- La publicación completa de la `0.8.0`, que quedó a medias. El código es el mismo de la `0.8.0`.
- El job que publica tiene 4 horas: con los módulos de voz y chat, compilar, probar y subir superó el límite de 90
  minutos y GitHub cortó la subida.

## [0.8.0] - 2026-12-08

**Incompleta:** no se publicaron `kore-speech`, `kore-speech-whisper`, `kore-test`, `kore-compiler`, el plugin de
Gradle ni parte de `kore-navigation`. Usar la `0.8.1`, que tiene el mismo código.

### Añadido

- `kore-speech` define el contrato común de voz con `SpeechRecognizer` y `SpeechEvent` e incluye
  `FakeSpeechRecognizer` para pruebas. Ofrece dictado editable y turnos de voz por silencio.
  En Web JS y Wasm usa el reconocedor del navegador.
- `kore-speech-whisper` añade transcripción local en Android, iOS y Desktop, con preparación y caché del modelo.
- `kore-agent-ui` ofrece un ViewModel y un chat en burbuja, panel o embebido. Incluye estilo y slots configurables,
  textos visibles y de accesibilidad configurables, respuestas en Markdown, pasos de herramientas,
  confirmación de operaciones y controles de dictado y modo voz. Kore registra el ViewModel
  automáticamente en Koin con `startKore`. En un arranque propio puedes cargar `AgentChatKore().koinModule`.
- En modo voz, la escucha se pausa durante el turno y las aprobaciones y se reanuda si el modo sigue activo.
  Cada envío requiere un enunciado completo. Si la captura falla antes del resultado final, se descarta el parcial.
- La muestra Desktop integra el chat sobre Notas y permite probar consultas y cambios con un cliente sin red.
- Guías de [chat del agente](site/src/content/docs/guias/kore-agent-ui.md) y
  [reconocimiento de voz](site/src/content/docs/guias/kore-speech.md).

## [0.7.0] - 2026-12-08

### Añadido

- `kore mcp` sirve el spec y el índice del proyecto por stdio. Con `kore.mcp=true`, el puente
  `kore-mcp` conecta la app de desarrollo al driver por WebSocket local autenticado y guarda
  las navegaciones observadas para `kore docs --observed`.

- La tarea Gradle `koreSpec` exporta el spec v2 de una app JVM. `kore docs` genera documentación,
  diagramas Mermaid e índices Markdown, `llms.txt` y JSONL, y comprueba la salida versionada en CI
  con `--check`. `--observed` agrega navegaciones de un archivo JSONL.

- `kore-agent` integra un asistente en la app con las herramientas del driver, permisos por llamada y un cliente de Claude.

- `kore-driver` consulta las pantallas activas y ejecuta intents y navegación en proceso, con herramientas JSON,
  guards y confirmación por orden. `driver = false` y el filtro `allow` limitan las operaciones disponibles.

- `KoreNavigation.history` publica las últimas 50 navegaciones efectivas del ámbito, con host, rutas, causa y momento.
  `External` identifica cambios como Adelante del navegador o una navegación directa con `NavController`.

- Deep links tipados con `KoreNavigation.open`, recepción diferida con `KoreDeepLinks` y URL de la pantalla
  activa en Web. El Kore spec v2 publica los patrones y la CLI permite elegirlos con `--deep-link`.

- `KoreNavigation.activeScreen(host)` expone las entradas efectivas por host y `dispatchAwaiting`
  espera el resultado de despacho de un intent sobre la instancia activa del ViewModel.
- `kore init` recibe enlaces en Android, iOS, Desktop y Web. El esquema y los dominios se
  configuran con `--link-scheme`, `--link-domains` y el bloque `deepLinks` de `kore.json`.
  `kore new screen --route-args` añade los argumentos obligatorios al patrón predeterminado.
- Guías del driver, agente, MCP de desarrollo y deep links, y referencia de `kore.json`.

### Cambiado

- La navegación observada registra el destino efectivo del guard. Atrás restaura la pantalla
  esperada tras un redirect y también respeta la pila del navegador.
- El spec v2 incluye patrones de deep links y exclusiones del driver.
- **Cambio incompatible.** Cada `@KoreScreen` de tipo `Screen` requiere `deepLink`. Usa un patrón o
  `KoreScreen.NO_LINK`. Los diálogos y las hojas pueden omitirlo.

### Eliminado

- **Cambio incompatible.** Se retira `KoreModel.description`. La descripción del ViewModel
  en el spec se toma de `@KoreScreen`.

### Migrar desde 0.6.0

1. Actualiza la CLI y alinea el plugin, los artefactos y `koreVersion` en `kore.json` a 0.7.0.
2. Declara `deepLink` con los nombres seriales de los argumentos obligatorios en cada
   `@KoreScreen` de tipo `Screen`, o usa `KoreScreen.NO_LINK`.
3. Mueve el texto de `@KoreModel(description = …)` a `@KoreScreen(description = …)`
   y conserva `@KoreModel` sin parámetros.
4. Si tu proyecto conserva ejemplos antiguos con `KoreGraph(start = …)`, pasa el inicio a
   `KoreNavHost(start = …)`. El constructor publicado en 0.6.0 ya usaba esta separación.
5. Conecta las entradas que uses con la [guía de Deep links](site/src/content/docs/guias/deep-links.md).
   Si versionas documentación generada, actualízala con `kore docs` y verifica con `kore docs --check`.

## [0.6.0] - 2026-12-07

Kore conecta las acciones del ViewModel con pantallas y grafos de navegación tipados en Compose Multiplatform.

### Añadido

- `@KoreScreen` registra pantallas como destinos tipados. `kore-navigation` reúne los destinos generados de la app
  para instalarlos en `KoreNavHost` o en un `NavHost` propio. Los ViewModels leen los argumentos con `route<R>()`.
- Las acciones pueden recibir un `Navigator` para encolar órdenes. Kore comprueba los destinos de `navigatesTo`
  y los resultados de `returnsResult`. `OnNavigation` consume las órdenes en Compose y `kore-test` permite
  verificarlas sin Compose. `back(result = …)` entrega el resultado como un intent a la pantalla anterior.
- `KoreGraph` permite asignar grafos a distintos hosts y elegir un host alternativo para tamaños compactos.
  Una Shell puede envolver el host y conservar una pila por entrada de menú. Las pantallas pueden sustituir
  u omitir la Shell. Las transiciones se configuran por pantalla, grafo o host.
- Los guards de grafo y pantalla pueden revalidar el acceso y redirigir a otro destino. `KoreNavigation`
  admite navegar por nombre serial y argumentos JSON. En Web, el host principal se integra con el historial
  del navegador.
- `kore init` genera un proyecto con `KoreNavHost`, los grafos `Public` y `Session` y la Shell `SessionShell`.
  Con `--no-shell` genera un solo grafo. `kore new screen` registra el destino con `@KoreScreen` y admite
  `--graph`, `--shell` y `--description`. `kore new graph` y `kore new shell` amplían la navegación del proyecto.

### Cambiado

- El Kore spec pasa a la versión 2. Publica pantallas, grafos, esquemas de argumentos de ruta, hosts, Shells,
  guards y transiciones. Para cada acción indica si recibe un `Navigator` y qué destinos y resultados declara.

### Obsoleto

- `KoreModel.description`. Declara la descripción de la pantalla con `@KoreScreen(description = …)`.

### Corregido

- KSP vuelve a resolver las dependencias entre módulos y a generar código para `commonMain` en proyectos
  Kotlin Multiplatform con Android y Desktop cuando iOS y Web están desactivados.

## [0.5.0] - 2026-12-06

### Añadido

- La CLI `kore`, en Go, crea un proyecto con la organización por defecto (`kore init`) y genera features,
  pantallas, casos de uso, repositorios, fuentes de datos, APIs y tests (`kore new …`), cada componente con su
  test. Tiene `--dry-run` y `--json` para agentes. Se instala con el binario del release o con
  `go install github.com/gucodero/kore/cli/cmd/kore@v0.5.0`.
- `kore-gradle-plugin` infiere la capa y la feature de cada módulo por su ruta
  (`:features:<f>:{domain,data,ui,fixture}`, `:apps:…`, `:core:…` y `:navigation:…`), o las toma de
  `kore { layer(…); feature(…) }`. Configura las dependencias de Kore de cada capa, y `koreCheckModules`, colgada de
  `check`, rechaza las dependencias que rompen el grafo. Los modos son `Strict`, `Warn` y `Off`.
- El artefacto `kore-annotations` reúne las anotaciones de `domain` y `data`, para que `domain` no dependa del
  runtime MVI. `kore` lo expone con `api` y los imports no cambian.
- `@KoreModel(description = …)` y `@Action(…, description = …)`. KSP genera el Kore spec de cada módulo, y la app
  los reúne en `koreSpec` y `koreSpecToJson()`. El esquema está en `doc/kore-spec.schema.json`.
- Los ViewModels con intents `@Serializable` admiten `dispatch(type, json)`, que pasa por la misma cola que
  `exec()`. El spec publica el `type` de cada intent despachable y su `inputSchema` en JSON Schema 2020-12. Un
  `type` desconocido o un JSON inválido llega a `UncaughtIntentErrors` como `KoreIntentDecodingException`.
- `@Description` documenta intents y campos de intents y de `UiState`. `@Min`, `@Max`, `@DecimalMin`,
  `@DecimalMax`, `@Length`, `@Pattern`, `@Size` y `@NotBlank` restringen los campos de los intents.
  - KSP rechaza los usos inválidos.
  - `dispatch(type, json)` valida el JSON recibido antes de la acción y, si falla, reporta
    `KoreIntentValidationException` con cada violación y su JSON Pointer.
  - `@Pattern` exige `@Length(max = …)`.

### Cambiado

- `kore-gradle-plugin` requiere Gradle 9.6.0 o posterior.
- `KoreViewModel.execUiIntent` es final, para que `exec()` y `dispatch(type, json)` pasen por el mismo punto de
  entrada. Para observar los intents, hazlo en las acciones o en `UncaughtIntentErrors`.

## [0.4.0] - 2026-12-06

### Añadido

- `startKore()` y `startKore { … }`: la app arranca Koin con los módulos de Kore en una sola llamada, sin tocar Koin
  en el caso simple. El bloque se aplica antes de cargar `koreModules` (logger, `allowOverride`, `androidContext`,
  propiedades, módulos extra). En una clave repetida gana la definición de Kore, o falla el arranque con
  `allowOverride(false)`. Para reemplazar una definición de Kore, usa `loadKoinModules(…)` después de arrancar o
  `startKoin` a mano, que sigue funcionando. Son dos sobrecargas para que Swift pueda llamar
  `KoreStartKt.startKore()`.
- `kore-gradle-plugin`: la tarea cacheable `generateKoreStart` escribe `startKore` en `KoreStart.kt` del paquete de
  la app al sincronizar el IDE (con `prepareKotlinIdeaImport` en JVM y KMP y con `generate<Variante>Sources` en
  Android), así que se resuelve antes de la primera compilación.
- `kore-compiler`: la opción `kore.start`. El plugin pasa `false` y KSP no genera `startKore`. Con KSP configurado a
  mano, KSP lo sigue generando en `KoreModules.kt`. Las apps con `@Kore` siguen con `AppKore().koinModules`.

## [0.3.0] - 2026-12-06

### Añadido

- `kore-gradle-plugin`: el plugin `com.gucodero.kore` configura KSP y agrega las dependencias de Kore en JVM y
  Kotlin Multiplatform. Incluye opciones para Compose, Ktorfit y tests, y se publica con su marcador.
- `kore-compiler`: genera una pista por módulo y descubre las dependencias al compilar. La app puede cargar los
  módulos generados con `koreModules` y omitir módulos por id con `exclude(…)`.

### Cambiado

- La app valida Ktorfit sobre todo lo que carga, incluidas las dependencias indirectas, y reúne los registros
  que llegan por varios caminos.
- La [demo de escritorio](samples/desktop/README.md) usa el plugin y carga las features de notas y «Acerca de»,
  con la red como dependencia indirecta compartida.

### Obsoleto

- `@KoreModule` y la lista de `@Kore(modules = …)` generan avisos. Siguen funcionando en la 0.3.0 y se quitarán
  en una versión posterior. La [guía](doc/guia.md#migrar-desde-las-entradas-anotadas) explica cómo migrar.

## [0.2.0] - 2026-12-06

### Añadido

- `kore`: `@UseCase`, `@Repository`, `@RemoteDS`, `@LocalDS` y `@DataSource` para declarar las capas, y
  `@Single`, `@Factory` y `@Named` para registrar e inyectar dependencias sin capa.
- `kore-compiler`: comprueba los nombres y la forma de cada declaración y detecta conflictos y duplicados en el
  módulo. Registra casos de uso, repositorios por su interfaz y fuentes de datos como `factory`. Genera también
  los registros de `@Single` y `@Factory` en clases y funciones, con nombres y enlaces a supertipos en clases.
- La app de ejemplo en capas: `AddNoteUC` evita notas repetidas, `NotesRepositoryImpl` delega en `NotesRemoteDS`
  y una función `@Single` aporta el `HttpClient`. La [guía](doc/guia.md#5-las-capas) recorre esas piezas.

### Cambiado

- El conflicto con `@KoinViewModel` se comprueba por su nombre calificado en los paquetes de Koin. Si la anotación
  no resuelve, el procesador todavía comprueba el nombre corto.
- Una función con `@KtorfitInstance` da error si tiene sobrecargas de primer nivel en el mismo paquete, incluso
  si vienen de una dependencia.
- Kore se compila con Kotlin 2.5.0 y `kore-compose` usa Compose Multiplatform 1.13.0: quien lo usa necesita Kotlin 2.5
  o más nuevo.

## [0.1.1] - 2026-12-06

### Corregido

- La publicación de `kore-compose` para `wasmJs`, que faltó en la `0.1.0`. El código es el mismo de la `0.1.0`.
- El release sube con plazos de red de 5 minutos y sin paralelismo: GitHub Packages tardó más de 30 s en responder
  una subida, Gradle la reintentó cuando el servidor ya la había guardado, recibió un 409 y cortó la publicación.

## [0.1.0] - 2026-12-06

**Incompleta:** no se publicó `kore-compose` para `wasmJs`. Usar la `0.1.1`, que tiene el mismo código.

La primera versión. Cinco artefactos con la misma versión, en el GitHub Packages de este repo, para Android, iOS
(`iosArm64` e `iosSimulatorArm64`), Desktop (JVM) y Web (`js` y `wasmJs`).

### Añadido

- `kore`: las anotaciones (`@KoreModel`, `@Action`, `@Kore`, `@KoreModule`, `@KoreManifest`) y el runtime MVI:
  `KoreViewModel`, con los marcadores `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`; los substates habilitados a
  mano, con duración o derivados del estado; la carga global; `UncaughtIntentErrors`; `AppSignal` y `onSignal`;
  `ResourceState` con sus funciones; `SingleJobHandler`; y `DispatcherProvider` / `KoreDispatchers`.
- `kore-test`: `runKoreTest`, `awaitIdle`, `awaitCondition` y `collectUiEffects`, para probar un `KoreViewModel` en
  `commonTest` con tiempo virtual.
- `kore-compiler`: el procesador KSP2. Genera el despacho de cada intent a su `@Action`, el módulo de Koin de cada
  módulo Gradle y el manifiesto de cada feature, y hace fallar la compilación si falta o sobra una `@Action`, si un
  punto de entrada está mal declarado o si la app lista una feature que no corrió el procesador.
- `kore-compose`: `Stateful<VM> { }` con sus interactores, `OnInit`, `OnUiEffect`, los componentes de cada substate
  (`DialogUiSubstate`, `BottomSheetUiSubstate`, `FlexModalUiSubstate`, `ModalUiSubstate`, `SnackbarHostUiSubstate`),
  los substates globales (`GlobalUiSubstate`) y `ScreenPreview`.
- `kore-ktorfit`: `@Api` (con alias, también de otro módulo), `@KtorfitInstance` y `@KtorfitManifest`. El procesador
  registra en Koin las APIs de Ktorfit y sus instancias, y la app valida al compilar que cada API tenga la suya.
- La documentación: [Usar Kore](doc/guia.md), [El procesador](doc/procesador.md) y
  [Testear un ViewModel](doc/testear.md), y la app de ejemplo de [`samples/desktop`](samples/desktop/README.md).

[Sin publicar]: https://github.com/gucodero/kore/compare/v0.9.0...HEAD
[0.9.0]: https://github.com/gucodero/kore/compare/v0.8.1...v0.9.0
[0.8.1]: https://github.com/gucodero/kore/compare/v0.8.0...v0.8.1
[0.8.0]: https://github.com/gucodero/kore/compare/v0.7.0...v0.8.0
[0.7.0]: https://github.com/gucodero/kore/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/gucodero/kore/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/gucodero/kore/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/gucodero/kore/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/gucodero/kore/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/gucodero/kore/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/gucodero/kore/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/gucodero/kore/releases/tag/v0.1.0
