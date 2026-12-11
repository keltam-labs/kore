# Plan de Kore

Kore es un framework MVI para Kotlin Multiplatform y Compose Multiplatform, que se publica en GitHub Packages. El
objetivo: que el ViewModel declare qué función atiende cada intent con `@Action` y que un procesador KSP genere el
despacho y el registro en Koin.

El primer consumidor será una app de escritorio en Compose Multiplatform.

## Estado

| Fase | Estado |
|---|---|
| 0. Esqueleto | Hecha (`21758b8`). Falta comprobar que GitHub Packages resuelve desde otro proyecto, con la `0.1.1`. |
| 1. `kore` | Hecha (`7a82f6f`), seguida de una ronda de correcciones antes de la primera versión, que agregó `kore-test` y [la guía de tests](testear.md). |
| 2. `kore-compiler` | Hecha: el procesador del despacho y del registro en Koin, con tests JVM y los módulos de prueba de `fixtures/`. La parte de Ktorfit llegó con la fase 4. |
| 3. `kore-compose` | Hecha: `Stateful` con sus interactores, `OnInit`, los componentes de cada substate, los substates globales y `ScreenPreview`, con tests de Compose en escritorio. |
| 4. `kore-ktorfit` | Hecha: `@Api` (con alias), `@KtorfitInstance` y `@KtorfitManifest`; el procesador las registra en Koin y las valida entre módulos, con tests de compilación y los módulos de prueba usando Ktorfit de verdad. |
| 5. Ejemplo, documentación y `v0.1.0` | Hecha: la app de ejemplo de `samples/desktop`, [la guía de uso](guia.md), [la referencia del procesador](procesador.md) y el `CHANGELOG.md`. |

La `0.1.0` es la primera versión, y con ella termina este plan (su publicación quedó incompleta y la completa la `0.1.1`). Lo que viene después (Clean Architecture y una CLI)
está en la [hoja de ruta](hoja-de-ruta.md), y cada cambio se anota en el [CHANGELOG](../CHANGELOG.md), en «Sin
publicar».

---

## Decisiones tomadas

| Tema | Decisión |
|---|---|
| Repositorio | Uno solo, `gucodero/kore` (público), con varios artefactos que se publican juntos con la misma versión. El procesador genera código que llama al runtime: una versión de uno solo funciona con la misma del otro. Quien usa Kore declara una sola versión en su catálogo (`version.ref = "kore"`) y Dependabot o Renovate las suben juntas; un error de compilación dentro de un archivo generado suele querer decir que no coinciden. El procesador no comprueba que su versión coincida con la de `kore` (decidido en la fase 2): con una sola versión en el catálogo no hace falta, y la comprobación se puede agregar después sin romper a nadie. |
| Alcance | Despacho de intents con `@Action`, registro en Koin, APIs de Ktorfit (artefacto aparte), `AppSignal` y `ResourceState`. **Sin** telemetría. |
| Plataformas | Android, iOS, Desktop (JVM) y Web (`js` y `wasmJs`). `commonTest` corre en Desktop, en los tests de host de Android (`testAndroidHostTest`: en la JVM, sin Robolectric, así que no ejercitan el `Looper` ni el `Dispatchers.Main` de Android), en `js` y `wasmJs` (navegador) y en iOS. |
| Publicación | GitHub Packages (`https://maven.pkg.github.com/gucodero/kore`), con un tag `vX.Y.Z` en `main`. El workflow rechaza, antes de compilar, los tags con otra forma y los que apuntan a un commit fuera de `main`. Va en dos pasos: `build publishToMavenLocal` compila, prueba y arma las publicaciones, y solo si todo pasó `publish` sube. Las tareas de subida se niegan a correr sin credenciales, con una `kore.version` que no sea `X.Y.Z` o con `kore.ios=false`. Las credenciales salen de una sola fuente: en GitHub Actions, de `GITHUB_ACTOR` / `GITHUB_TOKEN`; fuera de él, de `gucodero.gpr.*`. |
| Coordenadas | `com.gucodero.kore:<artefacto>:<versión>`; paquete raíz `com.gucodero.kore`. |
| Paquetes de `kore` | Son parte de la API que nombrará `KoreNames.kt`. En `com.gucodero.kore`: `KoreViewModel`, las anotaciones (`@KoreModel`, `@Action`, `@Kore`, `@KoreModule`, `@KoreManifest`), los marcadores `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`, `UncaughtIntentErrors`, `AppSignal` y `onSignal`, `ResourceState` con sus funciones, `PendingWork` y `PendingWorkOwner`, `DispatcherProvider`, `PlatformDispatchers` y `KoreDispatchers`. En `com.gucodero.kore.handler`: las interfaces `*Handler` con sus fábricas (`uiStateHandler`, `uiIntentHandler`, `uiEffectHandler`, `uiSubstateHandler`, `loaderHandler`), las extensiones de `UiSubstateHandler` y `LoaderHandler`, y `SingleJobHandler` / `singleJobHandler`. No hay más paquetes en `kore`; `kore-compose` usa `com.gucodero.kore.compose` y `kore-ktorfit`, `com.gucodero.kore.ktorfit`. |
| Licencia | MIT ([`LICENSE`](../LICENSE)). |

### Conceptos

| Nombre | Qué es | Estado |
|---|---|---|
| `KoreViewModel` | El ViewModel base | En `kore` |
| `@KoreModel` | Marca un ViewModel para que Kore genere su despacho y su registro | La anotación está en `kore`; el código lo genera `kore-compiler` |
| `@Action` | Una función que atiende uno o varios intents | Ídem |
| `@Kore` / `@KoreModule` | Puntos de entrada de la app y de cada módulo Gradle | Ídem |
| `@KoreManifest` | La marca de que una feature corre Kore; no se escribe a mano | En `kore`, sin argumentos: `kore-compiler` la genera en cada feature y la app comprueba que exista |
| `@Api`, `@KtorfitInstance`, `@KtorfitManifest` | Las APIs de Ktorfit, las instancias que las crean y, por feature, las instancias que declara y las que pide (generada) | En `kore-ktorfit`, paquete `com.gucodero.kore.ktorfit` |
| `UiState` | Lo que se renderiza | En `kore` |
| `UiIntent` | UI → VM | En `kore` |
| `UiEffect` | VM → UI, de un solo disparo (navegar, resultados) | En `kore` |
| `UiSubstate` | Diálogos, bottom sheets, modales y snackbars conmutables | En `kore` |
| `bindKoreIntents` | El enganche del despacho generado. Pide `@OptIn(KoreInternalApi::class)` | En `kore` |
| `KoreInternalApi` | Marca lo público que solo usan el código generado, `kore-compose` y los tests (`bindKoreIntents`, `initialize`, `isInitialized`, `markInitialized`). Pide opt-in con nivel `ERROR` y puede cambiar sin aviso | En `kore-annotations`. También la usa `kore-sync` |
| `DispatcherProvider` / `KoreDispatchers` | Los dispatchers del ViewModel y el proveedor actual, que un test cambia | En `kore` |
| `UncaughtIntentErrors` | Los errores de los intents que nadie atrapó | En `kore` |
| `PendingWork` / `PendingWorkOwner` | El contador de intents en curso, para que un test espere | En `kore` |
| `AppSignal`, `ResourceState`, `LoaderHandler`, `SingleJobHandler` | Señales entre pantallas, el estado de un recurso que se carga, la carga global y un trabajo único con debounce | En `kore` |
| `runKoreTest`, `awaitIdle`, `awaitCondition`, `collectUiEffects` | El soporte para testear un `KoreViewModel` | En `kore-test` |
| `GlobalUiSubstate` / `GlobalUiSubstateStore` | Substates que puede mostrar cualquier pantalla | En `kore-compose` |
| `DialogUiSubstate`, `BottomSheetUiSubstate`, `ModalUiSubstate`, `FlexModalUiSubstate`, `SnackbarHostUiSubstate` | Cómo se dibuja cada substate | En `kore-compose` |
| `Stateful`, `StatefulScope`, `ScreenPreview`, `OnInit` | La capa de Compose: la pantalla con su ViewModel y sus interactores | En `kore-compose` |

En el ViewModel, un substate se habilita con `enable()` sobre el valor (o `enable(duration = 3.seconds)`, que recibe
un `Duration` y lo cierra al pasar ese tiempo), se reemplaza sin cerrarlo con `enableOrReplace()`, se cierra con
`disableUiSubstate<T>()`, que no pide un valor, y se deriva del estado con `deriveUiSubstate`. `enable()` y
`enableOrReplace()` usan el slot de la clase del valor, aunque se declare con su supertipo; para el slot de un
supertipo está `enableUiSubstate(Supertipo::class, valor)`. `disableAllUiSubstates()` cierra los que se habilitan a
mano, pero deja abiertos los derivados que el estado sigue pidiendo: los vuelve a derivar. La pantalla observa un
substate con `observeUiSubstate` (un `StateFlow<E?>`), el estado con `uiStateFlow` (un `StateFlow<S>` de solo
lectura) y los efectos con `collectUiEffects`. En Compose, dentro de `Stateful<VM> { }`, los interactores son
`uiState()`, `execUiIntent(intent)`, `OnUiEffect { }`, `isLoading()`, `uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`,
`UiSubstateIsEnabled<T> { }`, `enableUiSubstate`, `disableUiSubstate<T>()`, `disableAllUiSubstates()` y
`OnInit { }`.

---

## Artefactos

```
gucodero/kore
├── kore-compiler/   JVM: procesador KSP2 + KotlinPoet
├── kore/            KMP: anotaciones + runtime MVI (sin Compose)
├── kore-test/       KMP: soporte de tests (runKoreTest, awaitIdle, awaitCondition, collectUiEffects)
├── kore-compose/    KMP + Compose Multiplatform: la capa de UI
├── kore-ktorfit/    KMP: @Api y @KtorfitInstance
├── fixtures/        módulos de prueba del procesador (feature y app); no se publican
├── samples/desktop/ la app de ejemplo, de escritorio (feature y app); no se publica
├── build-logic/     convention plugins (librería KMP, librería JVM, publicación)
└── doc/             documentación en español; el isotipo, en doc/assets/
```

| Artefacto | Contenido | Depende de |
|---|---|---|
| `kore` | Las anotaciones; `KoreViewModel`; los handlers de estado, intents, efectos, substates y carga; `UncaughtIntentErrors`, `PendingWork`, `AppSignal`, `SingleJobHandler` y `ResourceState`. Los handlers y `SingleJobHandler` van en `com.gucodero.kore.handler`; el resto, en la raíz | `kotlinx-coroutines-core`, `lifecycle-viewmodel` y `lifecycle-viewmodel-savedstate` (JetBrains, KMP), `koin-core` y `koin-core-viewmodel`, todas como `api` (el código generado usará las de Koin en el módulo de quien usa Kore). En `desktopMain`, `kotlinx-coroutines-swing` como `runtimeOnly`, que da `Dispatchers.Main` en escritorio |
| `kore-test` | `runKoreTest`, `awaitIdle`, `awaitCondition`, `collectUiEffects` | `kore`, `kotlinx-coroutines-test` (las dos `api`) |
| `kore-compose` | `Stateful`, sus interactores (el loader, `isLoading()`, entre ellos), `OnInit`, los componentes de cada substate, `GlobalUiSubstate` / `GlobalUiSubstateStore` y `ScreenPreview` | `kore`, `runtime` y `ui` de Compose Multiplatform y `koin-compose-viewmodel`, como `api` (la API pública usa sus tipos, y `Stateful<VM>` es `inline` y llama a `koinViewModel()`); `foundation` y `material3`, como `implementation`. En `desktopTest`, `ui-test` |
| `kore-ktorfit` | `@Api`, `@KtorfitInstance` y `@KtorfitManifest`, en `com.gucodero.kore.ktorfit` | `kore`, `ktorfit-lib` (las dos `api`) |
| `kore-compiler` | El procesador KSP: valida los `@KoreModel`, sus `@Action` y el punto de entrada, y genera el despacho, el módulo de Koin y el manifiesto de cada feature | `symbol-processing-api`, `kotlinpoet`, `kotlinpoet-ksp`. No depende de los otros artefactos: los nombra por su nombre calificado (`KoreNames.kt`); sus tests compilan contra `kore` |

Las anotaciones van en `kore`, no en un artefacto propio: el que usa Kore siempre necesita el runtime,
y así son tres dependencias en vez de cuatro (`kore`, `kore-compose`, y el procesador en `ksp`).
`kore-ktorfit` es opcional: el procesador solo genera el registro de APIs si encuentra sus anotaciones. `kore-test`
también es opcional y va solo en `commonTest`.

### Cómo se usa

La configuración real está en la app de ejemplo: los `build.gradle.kts` de
[`samples/desktop/notes`](../samples/desktop/notes/build.gradle.kts) (una feature) y
[`samples/desktop/app`](../samples/desktop/app/build.gradle.kts) (la app), que piden los artefactos con
`project(":kore")` en vez de coordenadas. En un proyecto que usa Kore publicado, el catálogo declara una sola versión:

```toml
# gradle/libs.versions.toml
[versions]
kore = "0.1.1"

[libraries]
kore = { module = "com.gucodero.kore:kore", version.ref = "kore" }
kore-compose = { module = "com.gucodero.kore:kore-compose", version.ref = "kore" }
kore-compiler = { module = "com.gucodero.kore:kore-compiler", version.ref = "kore" }
kore-test = { module = "com.gucodero.kore:kore-test", version.ref = "kore" }
# Opcionales, para las APIs de Ktorfit (ver «Ktorfit» en el README)
kore-ktorfit = { module = "com.gucodero.kore:kore-ktorfit", version.ref = "kore" }
ktorfit-ksp = { module = "de.jensklingenberg.ktorfit:ktorfit-ksp", version = "2.7.5" }
```

La configuración de un módulo multiplataforma está en «El procesador» del README, y el recorrido de una pantalla, en
[Usar Kore](guia.md).

Las credenciales para leer el paquete se explican en la sección [«Usarlo» del README](../README.md#usarlo).

---

## Decisiones de diseño

Están en el código y en su KDoc.

| Tema | Decisión |
|---|---|
| Telemetría | Kore no instrumenta nada: el despacho generado llama directamente a la `@Action`. |
| Hilos | El ViewModel vive en el `main` de su `DispatcherProvider`, también en la app: el hilo principal. Desde cualquier hilo: enviar intents, leer y observar (estado, substates, carga, efectos, `pendingWork`), `AppSignal` y `UncaughtIntentErrors`. Todo lo demás, en `main`, y por eso no se sincroniza. La regla está en el KDoc de `KoreViewModel`. |
| Dispatchers | `DispatcherProvider` / `KoreDispatchers.provider` es la única fuente del dispatcher del ViewModel: el scope, los substates temporizados, `singleJobHandler()` y los intents. En la app es `PlatformDispatchers`. Tiene un solo dispatcher, `main`. Deja a un test poner un dispatcher de test sin `Dispatchers.setMain`, porque con él instalado Kore no toca `Dispatchers.Main`: uno sin confinar en `main` ejecuta cada intent de inmediato, y uno propio, distinto del de `runTest`, deja ver qué corre en `main`. `runKoreTest` (`kore-test`) instala uno sin confinar con el reloj de `runTest`. |
| Scope del ViewModel | `KoreViewModel` le pasa su scope a `ViewModel(scope)`, así que fuera de la clase es el `viewModelScope` de androidx. |
| Intents | El runtime lanza una corrutina por intent, en el orden en que llegan: ninguno cancela ni espera a otro. La cola se lee en `main` y no tiene tope: ninguna ráfaga se descarta. Al cancelarse el scope, los intents que siguen en la cola se descartan sin ejecutarse. |
| Intents sin despacho | Si nadie llama a `bindKoreIntents` (un ViewModel creado fuera del módulo de Koin generado, o un test que lo olvida), los intents esperan sin atenderse. A los 5 segundos del primer intent, Kore avisa una vez en `UncaughtIntentErrors`, y el mensaje de `awaitIdle` (`kore-test`) sugiere esa causa. No avisa enseguida porque un intent enviado desde el `init` llega antes de que se conecte el despacho. |
| Estado | Vive en memoria, igual que `isInitialized`: no sobrevive a la muerte del proceso. El `SavedStateHandle` solo le da a `defaultUiState` los argumentos de la navegación. Persistir el estado exigiría una cota o un serializador para `UiState`. Un `UiStateHandler` propio implementa `compareAndSetUiState`, que es abstracto y tiene que ser atómico: `updateUiState` depende de eso para no perder un cambio hecho desde otro hilo. |
| `setUiState { }` | Delega en `updateUiState`: el reductor puede correr más de una vez, así que debe ser puro y no puede suspender. Lo que hay que esperar se calcula antes (`val items = repo.load(); setUiState { copy(items = items) }`). |
| Substates derivados | `deriveUiSubstate` los vuelve a evaluar solo cuando el estado cambia (por `equals`), entre por donde entre el cambio: `setUiState(valor)`, `compareAndSetUiState`, `updateUiState { }` o `setUiState { }`. Asignar un estado igual al actual no los vuelve a evaluar. `disableAllUiSubstates()` no los deja cerrados: cierra todos y los vuelve a derivar. |
| Substates temporizados | Habilitar con tiempo un substate ya habilitado toma el valor nuevo y reinicia el reloj. Cerrarlo, reemplazarlo, habilitarlo sin tiempo o deshabilitar todos (`disableAllUiSubstates`) cancela su temporizador pendiente. |
| Errores no atrapados | Sin `install`, Kore imprime la traza de cada error con `printStackTrace()`. `UncaughtIntentErrors.install { error -> … }` reemplaza ese registro por la función de la app (un reporte de fallos, un log) y `uninstall` vuelve al de por defecto. Con `collect` la UI puede mostrarlos: es *conflated* (un `collect` tardío recibe solo el último error) y cada error va a un solo collector, así que se colecta en un solo lugar (la raíz de la UI). Una `CancellationException` que no viene de cancelar el intent o al oyente (la de un `withTimeout` que vence dentro de la acción o del listener) se reporta como error; la cancelación propia, no. Un error que llega dos veces seguidas se registra una vez: si falla el despacho de un intent a `main`, coroutines entrega el mismo error a la corrutina del intent y al lector de la cola. |
| Efectos | Se atienden de a uno y en el orden en que se enviaron: un manejador que suspende (navegar) demora al siguiente, pero no lo cancela; lo que se reemplaza (diálogos, snackbars) es un `UiSubstate`. `OnUiEffect { }` sigue esta regla. Se guardan hasta 64 efectos sin recibir; con más, el nuevo se descarta y llega a `UncaughtIntentErrors` como `IllegalStateException` («Efecto <Clase> descartado: hay 64 pendientes sin recibir»). |
| `AppSignal` | Una difusión sin replay: cada señal llega a todos los oyentes suscritos cuando se envía, una señal sin oyentes se descarta y un error del listener va a `UncaughtIntentErrors` sin cortar la escucha. |
| `ResourceState` | Las variantes se comparan por valor (`data class`). `Error` es `(data, error, cause)`: los datos previos, el mensaje para la UI y la excepción que lo causó, que se compara por identidad. |
| Trabajo en curso | `PendingWork` / `PendingWorkOwner` cuentan los intents en curso del ViewModel. Solo los cuenta el runtime (`begin`, `end` y el constructor de `PendingWork` son internos: desde fuera se obtiene de un `PendingWorkOwner`), y nada espera por ellos en la app: los tests lo esperan con `awaitIdle(viewModel)` de `kore-test`. |
| API interna | Lo que solo usan el código generado, `kore-compose` y los tests lleva `@KoreInternalApi` y pide `@OptIn(KoreInternalApi::class)`. |
| Diseño visual | Kore no trae tema ni componentes propios. `SnackbarHostUiSubstate` recibe el composable de cada snackbar en su `SnackbarUiSubstate` y `ScreenPreview` no aplica tema: lo envuelve la app. Los diálogos y bottom sheets no pintan fondo ni forma: los dibuja el contenido. |
| Tamaño de ventana | `FlexModalUiSubstate` mide la ventana (`LocalWindowInfo`), no el lugar donde se declara, porque el modal se dibuja en una ventana aparte; `BoxWithConstraints` mediría el lugar. El ancho de corte es un parámetro (`dialogMinWidth`, 600 dp por defecto). |
| Textos | Sin recursos en Kore: los textos los pasa la app. |
| Inyección | Koin: `Stateful<VM>` obtiene el ViewModel con `koinViewModel()`, que le da su `SavedStateHandle` (lo comprueba un test de escritorio). `Stateful(handlerFactory = { … })` acepta uno que no viene de Koin. |
| Manifiesto | `kore` no sabe de Ktorfit: `@KoreManifest` es solo la marca de que una feature corre Kore, y las instancias de Ktorfit van en `@KtorfitManifest`, de `kore-ktorfit`, que Kore genera en la misma clase solo si la feature usa `@Api` o `@KtorfitInstance`. La app la lee si la tiene; si una feature la lleva y la app no depende de `kore-ktorfit` (no puede leerla), la compilación falla pidiéndolo. Otro artefacto que necesite validar entre módulos sumaría su propia anotación igual. |
| Substates globales | `GlobalUiSubstateStore` vive en `kore-compose` y es una clase, no un `object`: `kore` no cambia y no se suma otro objeto global a `AppSignal` y `UncaughtIntentErrors`. Declara cómo se dibujan los substates globales, y `GlobalUiSubstate` lo da a la UI con un `CompositionLocal` (el store puede salir de un `single` de Koin). Cada `Stateful` los dibuja con su propio ViewModel, que los habilita sobre sí mismo como cualquier substate (`ErrorDialog(message).enable()`), sin un `UiEffect` de por medio ni una interfaz del store en `kore`. |
| Previews | `ScreenPreview` da a cada `Stateful` de su contenido un handler de preview hecho con los handlers de `kore` (el de intents arranca con `initialize`): `Stateful<VM>` no llama a Koin, `OnInit` no corre y cada intent hace lo que la preview declara para su clase exacta. |
| Tests de Compose | Los tests que dibujan Compose (`runComposeUiTest`) corren solo en escritorio (`desktopTest`): en `js` y `wasmJs` pedirían un binario ejecutable con Skiko, y la lógica que prueban es común. Por eso el chequeo `checkComposeUiTestConfiguration*` del plugin está apagado en `kore-compose` y en `fixtures/app`. |
| Tests en el navegador | Los tests de `js` y `wasmJs` de todos los módulos corren en el navegador (`browser()`, ChromeHeadless), también los de `kore` y `kore-test`, que no tocan el DOM. Es donde corren las apps que usan Kore en la web; con `nodejs()` se probaría otro entorno y la configuración de los módulos se separaría, a cambio solo de no pedir Chrome, que el CI ya tiene. El klib publicado es el mismo con cualquiera de los dos. Decidido antes de la `0.1.0`. |

---

## Fases

Cada fase es una rama y un PR a `main`; el mantenedor fusiona.

0. **Esqueleto.** *Hecha.* Gradle con catálogo de versiones y `build-logic` (convention plugins: librería KMP con los
   seis targets, librería JVM, publicación a GitHub Packages). Versiones: las estables más recientes de Kotlin, KSP2,
   Compose Multiplatform, Koin y Ktorfit al empezar, fijadas en `gradle/libs.versions.toml`. CI en GitHub Actions con
   dos jobs: `build`, en Linux y sin los targets de iOS (solo compilan en Mac), que además corre
   `publishToMavenLocal` y comprueba el POM y el `.module` de cada artefacto; y `build-macos`, con todos los targets,
   iOS incluido, como el release (estos dos agregados llegaron con la ronda de correcciones de la fase 1). El release
   corre en macOS. Queda pendiente comprobar con la `0.1.0` que GitHub Packages resuelve desde otro proyecto.
1. **`kore`.** *Hecha.* Las anotaciones y el runtime, con sus tests (`KoreIntentBindingTest`, los de los handlers,
   `ResourceState`). Después, una ronda de correcciones agregó `kore-test`, con el que corren también los tests de
   `kore`, y la guía [Testear un ViewModel](testear.md).
2. **`kore-compiler`.** *Hecha.* El procesador, con los nombres del runtime en `KoreNames.kt`. Valida los
   `@KoreModel`, sus `@Action` y el punto de entrada, y genera `dispatch<ViewModel>Intent`, `<Entrada>.koinModule` o
   `<Entrada>.koinModules` (el archivo declara `@OptIn(KoreInternalApi::class)`) y `<Entrada>Manifest`. Lo prueban
   tests JVM de la lógica pura (`IntentCoverage`, los generadores); `KoreProcessorTest`, que compila código real con
   KSP (kctfork) contra `kore`, corre el registro generado con Koin y comprueba cada error; y los módulos de
   `fixtures/` (una feature y una app), configurados con `kspCommonMainMetadata` como lo haría quien usa Kore, que el
   CI compila y prueba en todos los targets. Los KDoc de las anotaciones y de `bindKoreIntents` quedaron revisados
   contra el código generado. La parte de Ktorfit llegó con la fase 4.
3. **`kore-compose`.** *Hecha.* `Stateful`, `StatefulScope`, los interactores (los de «Conceptos»), los componentes de cada
   substate, `GlobalUiSubstateStore`, el loader, `ScreenPreview` y `OnInit`. `OnInit` corre la inicialización si
   `isInitialized` es `false` y después llama a `markInitialized()` (no a `initialize`, que arranca el lector de
   intents); el arranque de las previews usa `initialize`. Su KDoc dice que, como `isInitialized` vive en memoria,
   tras recrear el proceso la inicialización vuelve a correr, y que `OnUiEffect { }` recibe los efectos de a uno y
   en orden. Los tests de Compose corren en escritorio (ver «Tests de Compose» en las decisiones de diseño), entre
   ellos uno que comprueba que `koinViewModel()` da el `SavedStateHandle` a un ViewModel registrado con `get()`.
   `fixtures/app` suma una pantalla con `Stateful<VM>` que compila en todos los targets. Los alias `compose.*`
   deprecados se cambiaron por coordenadas del catálogo, y `lifecycle-runtime-compose`, que no hizo falta, salió de
   las dependencias.
4. **`kore-ktorfit`.** *Hecha.* `@Api`, los alias (también de otro módulo Gradle), `@KtorfitInstance` y la validación
   entre módulos con `@KtorfitManifest` (ver «Manifiesto» en las decisiones de diseño). El procesador registra cada
   instancia como `single<Ktorfit>` (con `named(...)` si tiene nombre) y cada `@Api` con `create<Interfaz>()`, la
   función que genera Ktorfit. Lo prueban `KtorfitWiringTest` (la validación, sin compilar), `KtorfitProcessorTest`
   (compilaciones reales: el registro al correr, los alias, el manifiesto, la app con sus features, la app sin
   `kore-ktorfit` y cada error) y los módulos de `fixtures/`: la feature declara una `@Api` y corre el procesador de
   Ktorfit, y la app declara la instancia; `WiringTest` llama a la API con un `MockEngine` de Ktor en los cinco
   targets. Para los tests en el navegador, `fixtures/app` reemplaza en el bundle de karma un `import.meta` que trae
   kotlinx-io.
5. **Ejemplo y documentación.** *Hecha.* `samples/desktop` con dos módulos (app + feature) que ejercita todo lo anterior y
   compila en el CI; vive en este repo y no se publica. Documentación en `doc/`: la guía de uso de MVI con Kore, que
   enlaza [Testear un ViewModel](testear.md), y la referencia del procesador. Antes del tag, probar Kore en una app
   de escritorio. `CHANGELOG.md` (formato Keep a Changelog) con la sección `0.1.0` antes del tag, y una línea en
   «Publicar una versión» del README: antes de cada tag se añade la sección de la versión al CHANGELOG. El GitHub
   Release de la `v0.1.0`, con esa sección, se crea a mano: `release.yml` sigue con `contents: read`. Release
   `v0.1.0`, con la que termina este plan.

   Quedó así: la feature de notas (`NotesViewModel`, `NotesApi`, `NotesScreen` con su preview) y la app (las dos
   instancias de Ktorfit, un alias de `@Api`, la pantalla «Acerca de», un servidor de mentira con `MockEngine` y la
   raíz con un substate global). Sus tests son `NotesViewModelTest` (con `kore-test`) y `AppTest`, un test de Compose
   de la app entera con Koin. Los dos módulos son Kotlin JVM, con el procesador en `ksp(...)`: los módulos
   multiplataforma ya los cubre `fixtures/`. La app se abrió en macOS con `./gradlew :samples:desktop:app:run`. Los
   tests de `js` y `wasmJs` siguen en el navegador (ver «Tests en el navegador» en las decisiones de diseño).

---

## Pendiente de decidir

Nada: lo que estaba pendiente se decidió antes de la `0.1.0` y está en las decisiones de diseño.
