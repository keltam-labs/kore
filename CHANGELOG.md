# Changelog

Los cambios de cada versión de Kore. El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y
las versiones, [Semantic Versioning](https://semver.org/lang/es/). Mientras la versión sea `0.x`, una versión menor
puede romper la API.

## [Sin publicar]

### Añadido

- La CLI genera navegación tipada con `KoreNavHost`, los grafos `Public` y `Session` y la Shell
  `SessionShell`. Con `init --no-shell` genera un solo grafo. `new screen` registra el destino mediante
  `@KoreScreen` y admite `--graph`, `--shell` y `--description`. `new graph` y `new shell` agregan
  grafos y claves a `navigation/routes` e implementan las Shells en la app.

- Las acciones pueden recibir un `Navigator` y encolar órdenes para el host. Kore comprueba siempre
  `navigatesTo` y `returnsResult`. `OnNavigation` recibe las órdenes en Compose y `kore-test` permite
  verificarlas sin Compose. La app de escritorio abre «Acerca de» con esta API.
- `@KoreScreen` registra composables como destinos tipados. El artefacto `kore-navigation` reúne
  los destinos de la app, los instala en `KoreNavHost` o en un `NavHost` propio y decodifica rutas
  por nombre serial. Los ViewModels pueden leer sus argumentos con `route<R>()`.
- `KoreGraph` y las claves de guards y Shell viven en `kore-annotations`. La app de escritorio usa
  el registro generado para sus dos pantallas.

- Los grafos pueden asignarse a distintos hosts y declarar un host alternativo para tamaño compacto.
  La Shell envuelve al host, las pantallas pueden cambiarla o quitarla, y el menú puede guardar y
  restaurar la pila de cada entrada. Las transiciones se resuelven por pantalla, grafo y host.

- Guards de grafo y pantalla, con revalidación, redirects y publicación en el Kore spec.
- Resultados de `back(result = …)` por la cola de intents de la pantalla anterior.
- Navegación por nombre serial y JSON desde `KoreNavigation` e historial del navegador en el host principal de Web.

### Cambiado

- El Kore spec v2 publica pantallas, grafos y el esquema de argumentos de cada ruta. Incluye los hosts,
  las Shells y las transiciones declaradas.
- El Kore spec v2 publica las rutas y los resultados declarados por cada acción e indica si recibe un
  `Navigator`.

### Obsoleto

- `KoreModel.description`. Declara la descripción en `@KoreScreen(description = …)`.

### Corregido

- Los proyectos Kotlin Multiplatform con Android y Desktop compilan con Kore cuando iOS y Web están desactivados.
  KSP resuelve las dependencias entre módulos con el classpath de JVM y genera el código para `commonMain`.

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

[Sin publicar]: https://github.com/gucodero/kore/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/gucodero/kore/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/gucodero/kore/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/gucodero/kore/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/gucodero/kore/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/gucodero/kore/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/gucodero/kore/releases/tag/v0.1.0
