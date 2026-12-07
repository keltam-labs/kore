# Changelog

Los cambios de cada versión de Kore. El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y
las versiones, [Semantic Versioning](https://semver.org/lang/es/). Mientras la versión sea `0.x`, una versión menor
puede romper la API.

## [Sin publicar]

### Añadido

- CLI `kore` para iniciar proyectos multiplataforma y generar features, pantallas, casos de uso, repositorios, fuentes de datos, APIs y tests. Incluye simulación, salida JSON y soporte para Maven Local.

- `kore-annotations` reúne las anotaciones de capa y de registro en Koin. `kore` lo expone como dependencia de API y los imports se conservan.
- `@KoreModel` y `@Action` aceptan `description`. KSP genera el Kore spec de cada módulo y la app reúne los specs de sus dependencias en `koreSpec`, con un esquema JSON versionado.
- Los ViewModels con una jerarquía de intents `@Serializable` admiten `dispatch(type, json)`, que usa la misma cola
  que `exec()` y `execUiIntent`. Kore genera el decodificador cuando la raíz sellada y las hojas concretas llevan
  `@Serializable` y el módulo incluye `kotlinx-serialization-json`. Si falta esa dependencia, KSP avisa y conserva
  el despacho tipado. El serializer se busca al decodificar. Si falta o falla la decodificación,
  `UncaughtIntentErrors` recibe una `KoreIntentDecodingException`.
- El Kore spec publica `dispatchable` por ViewModel y el nombre serial en `type` de cada variante concreta,
  una sola vez. `action.handles` identifica el tipo de la primera acción compatible en el despacho generado.
  Los campos de los intents serializables respetan `@SerialName`, omiten `@Transient` e indican con `required`
  si se pueden omitir. `uiState.fields` incluye las propiedades con backing field, sin delegación y que no son privadas.
- `kore-gradle-plugin`: infiere la capa y la feature por la ruta Gradle y permite declararlas con `layer(…)` y
  `feature(…)`. Configura las dependencias de Kore por capa y valida las dependencias entre proyectos con
  `koreCheckModules` al ejecutar `check`. El modo por módulo puede ser `Strict`, `Warn` u `Off`.

- `@Description` documenta variantes y campos de intents y propiedades de `UiState`. Cada variante publica
  `inputSchema` con sus claves JSON, tipos y restricciones. El despacho externo valida los campos presentes
  en el JSON recibido dentro de la cola y reporta `KoreIntentValidationException` con rutas JSON Pointer si
  falla. Los campos omitidos toman los valores por defecto del código. El decodificador generado desactiva
  los alias de `@JsonNames` y valida campos sellados anidados en el formato `["nombreSerial", {…}]`.
  KSP avisa sobre restricciones visibles en subclases del polimorfismo abierto y emite un error si el
  tipo de un campo con restricciones queda sin resolver.
- `@Pattern` requiere `@Length(max = …)`. Kore omite su evaluación si falla `@Length` o `@NotBlank` en
  el mismo campo. KSP rechaza repeticiones sin cota superior de grupos con cuantificadores internos o
  alternativas que pueden solaparse. El esquema y el despacho usan los mismos patrones normalizados.
  `@NotBlank` y `\s` comparten la clase de espacios de `Char.isWhitespace()`. Cada regex distinta se
  compila una vez por archivo de despacho generado.

### Cambiado

- `kore-gradle-plugin` requiere Gradle 9.6.0 o posterior, el mínimo de AGP 9.5. KSP 2.3.15 requiere Gradle 8.13
  y el chequeo de dependencias de proyecto usa una API disponible desde Gradle 8.11.

- `KoreViewModel.execUiIntent` es final, para que `exec()` y `dispatch(type, json)` pasen por el mismo punto de
  entrada. Para observar los intents, hazlo en las acciones o en `UncaughtIntentErrors`.

### Corregido

- `koreCheckModules` ignora la dependencia de un proyecto hacia sí mismo, que el plugin KMP de Android agrega a los
  tests de host. Antes, cada módulo con capa fallaba `check`.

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

[Sin publicar]: https://github.com/gucodero/kore/compare/v0.4.0...HEAD
[0.4.0]: https://github.com/gucodero/kore/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/gucodero/kore/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/gucodero/kore/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/gucodero/kore/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/gucodero/kore/releases/tag/v0.1.0
