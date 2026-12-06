# Plan de Kore

Kore es un framework MVI para Kotlin Multiplatform y Compose Multiplatform, que se publicará en GitHub Packages. El
objetivo: que el ViewModel declare qué función atiende cada intent con `@Action` y que un procesador KSP genere el
despacho y el registro en Koin.

El primer consumidor será la app de sesiones de Claude (Compose Multiplatform, Desktop).

## Estado

| Fase | Estado |
|---|---|
| 0. Esqueleto | Hecha (`21758b8`). Falta comprobar que GitHub Packages resuelve desde otro proyecto: se hará con la `0.1.0`. |
| 1. `kore` | Hecha (`7a82f6f`), seguida de una ronda de correcciones antes de la primera versión, que agregó `kore-test` y [la guía de tests](testear.md). |
| 2. `kore-compiler` | Pendiente: el módulo está vacío. |
| 3. `kore-compose` | Pendiente: el módulo está vacío. |
| 4. `kore-ktorfit` | Pendiente: el módulo está vacío. |
| 5. Ejemplo, documentación y `v0.1.0` | Pendiente. |
| 6. Usarlo en la app de sesiones de Claude | Pendiente. |

No hay ninguna versión publicada: la `0.1.0` será la primera. Los módulos vacíos tienen un archivo de relleno para
que se publiquen con la misma versión que los demás. Actualizar esta tabla y la del README es parte de cerrar cada
fase.

---

## Decisiones tomadas

| Tema | Decisión |
|---|---|
| Repositorio | Uno solo, `gucodero/kore` (público), con varios artefactos que se publican juntos con la misma versión. El procesador genera código que llama al runtime: una versión de uno solo funciona con la misma del otro. |
| Alcance | Despacho de intents con `@Action`, registro en Koin, APIs de Ktorfit (artefacto aparte), `AppSignal` y `ResourceState`. **Sin** telemetría. |
| Plataformas | Android, iOS, Desktop (JVM) y Web (`js` y `wasmJs`). |
| Publicación | GitHub Packages (`https://maven.pkg.github.com/gucodero/kore`), con un tag `vX.Y.Z` en `main`. El workflow rechaza, antes de compilar, los tags con otra forma y los que apuntan a un commit fuera de `main`. Va en dos pasos: `build publishToMavenLocal` compila, prueba y arma las publicaciones, y solo si todo pasó `publish` sube. |
| Coordenadas | `com.gucodero.kore:<artefacto>:<versión>`; paquete raíz `com.gucodero.kore`. |
| Licencia | MIT ([`LICENSE`](../LICENSE)). |

### Conceptos

| Nombre | Qué es | Estado |
|---|---|---|
| `KoreViewModel` | El ViewModel base | En `kore` |
| `@KoreModel` | Marca un ViewModel para que Kore genere su despacho y su registro | La anotación está en `kore`; el código lo generará `kore-compiler` (fase 2) |
| `@Action` | Una función que atiende uno o varios intents | Ídem |
| `@Kore` / `@KoreModule` | Puntos de entrada de la app y de cada módulo Gradle | Ídem |
| `@KoreManifest` | Lo que un módulo Gradle necesita de los demás (hoy, instancias de Ktorfit); no se escribe a mano | La anotación está en `kore`; la generará y validará `kore-compiler` (fase 4) |
| `UiState` | Lo que se renderiza | En `kore` |
| `UiIntent` | UI → VM | En `kore` |
| `UiEffect` | VM → UI, de un solo disparo (navegar, resultados) | En `kore` |
| `UiSubstate` | Diálogos, bottom sheets, modales y snackbars conmutables | En `kore` |
| `bindKoreIntents` | El enganche del despacho generado. Pide `@OptIn(KoreInternalApi::class)` | En `kore` |
| `KoreInternalApi` | Marca lo público que solo usan el código generado, `kore-compose` y los tests (`bindKoreIntents`, `initialize`, `isInitialized`, `markInitialized`). Pide opt-in con nivel `ERROR` y puede cambiar sin aviso | En `kore` |
| `DispatcherProvider` / `KoreDispatchers` | Los dispatchers del ViewModel y el proveedor actual, que un test cambia | En `kore` |
| `UncaughtIntentErrors` | Los errores de los intents que nadie atrapó | En `kore` |
| `PendingWork` / `PendingWorkOwner` | El contador de intents en curso, para que un test espere | En `kore` |
| `AppSignal`, `ResourceState`, `LoaderHandler`, `SingleJobHandler` | Señales entre pantallas, el estado de un recurso que se carga, la carga global y un trabajo único con debounce | En `kore` |
| `runKoreTest`, `awaitIdle`, `awaitUiState` | El soporte para testear un `KoreViewModel` | En `kore-test` |
| `GlobalUiSubstate` / `GlobalUiSubstateStore` | Substates que puede mostrar cualquier pantalla | Fase 3 |
| `DialogUiSubstate`, `BottomSheetUiSubstate`, `ModalUiSubstate`, `FlexModalUiSubstate`, `SnackbarHostUiSubstate` | Cómo se dibuja cada substate | Fase 3 |
| `Stateful`, `StatefulScope`, `ScreenPreview`, `OnInit` | La capa de Compose: la pantalla con su ViewModel y sus interactores | Fase 3 |

En el ViewModel, un substate se habilita con `E.enable()` (o `E.enable(timeMillis = …)`, que lo cierra al pasar ese
tiempo), se reemplaza sin cerrarlo con `E.enableOrReplace()`, se cierra con `E.disable()` y se deriva del estado
con `deriveUiSubstate`. En Compose, los interactores serán `OnUiEffect { }`, `uiSubstate<T>()`,
`uiSubstateIsEnabled<T>()`, `UiSubstateIsEnabled<T> { }`, `enableUiSubstate`, `disableUiSubstate<T>()` y
`disableAllUiSubstates()`.

---

## Artefactos

```
gucodero/kore
├── kore-compiler/   JVM: procesador KSP2 + KotlinPoet (vacío hasta la fase 2)
├── kore/            KMP: anotaciones + runtime MVI (sin Compose)
├── kore-test/       KMP: soporte de tests (runKoreTest, awaitIdle, awaitUiState)
├── kore-compose/    KMP + Compose Multiplatform: la capa de UI (vacío hasta la fase 3)
├── kore-ktorfit/    KMP: @Api y @KtorfitInstance (vacío hasta la fase 4)
├── build-logic/     convention plugins (librería KMP, librería JVM, publicación)
└── doc/             documentación en español
```

En la fase 5 se sumará `samples/desktop/`, una app de ejemplo que compilará con Kore en el CI y no se publicará.

| Artefacto | Contenido | Depende de |
|---|---|---|
| `kore` | Las anotaciones; `KoreViewModel`; los handlers de estado, intents, efectos, substates y carga; `UncaughtIntentErrors`, `PendingWork`, `AppSignal`, `SingleJobHandler` y `ResourceState` | `kotlinx-coroutines-core`, `lifecycle-viewmodel` y `lifecycle-viewmodel-savedstate` (JetBrains, KMP), `koin-core` y `koin-core-viewmodel`, todas como `api` (el código generado usará las de Koin en el módulo de quien usa Kore). En `desktopMain`, `kotlinx-coroutines-swing` como `runtimeOnly`, que da `Dispatchers.Main` en escritorio |
| `kore-test` | `runKoreTest`, `awaitIdle`, `awaitUiState` | `kore`, `kotlinx-coroutines-test` (las dos `api`) |
| `kore-compose` | Tendrá `Stateful`, sus interactores, los componentes de cada substate, el loader, `ScreenPreview` y `OnInit` | `kore` (`api`), Compose Multiplatform (`runtime`, `foundation`, `material3`, `ui`), `lifecycle-runtime-compose`, `koin-compose-viewmodel` |
| `kore-ktorfit` | Tendrá `@Api` y `@KtorfitInstance` | `kore`, `ktorfit-lib` (las dos `api`) |
| `kore-compiler` | Será el procesador KSP | `symbol-processing-api`, `kotlinpoet`, `kotlinpoet-ksp`. No depende de los otros artefactos: los nombrará por su nombre calificado (`KoreNames.kt`) |

Las anotaciones van en `kore`, no en un artefacto propio: el que usa Kore siempre necesita el runtime,
y así son tres dependencias en vez de cuatro (`kore`, `kore-compose`, y el procesador en `ksp`).
`kore-ktorfit` es opcional: el procesador solo generará el registro de APIs si encuentra sus anotaciones. `kore-test`
también es opcional y va solo en `commonTest`.

### Cómo se usará (objetivo)

Nada de esto funciona todavía: es lo que tiene que funcionar al publicar la `0.1.0`.

```kotlin
// build.gradle.kts de un módulo con pantallas
plugins { id("com.google.devtools.ksp") }

kotlin {
    sourceSets.commonMain.dependencies {
        implementation("com.gucodero.kore:kore:0.1.0")
        implementation("com.gucodero.kore:kore-compose:0.1.0")
    }
}
dependencies {
    add("kspCommonMainMetadata", "com.gucodero.kore:kore-compiler:0.1.0")
}
```

```kotlin
@KoreModel
class SessionViewModel(
    savedStateHandle: SavedStateHandle,
    private val sessions: SessionRepository,
) : KoreViewModel<SessionUiState, SessionUiIntent, SessionUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { SessionUiState() },
) {
    @Action(SessionUiIntent.Initialization::class)
    suspend fun load() { … }

    @Action(SessionUiIntent.Close::class)
    fun close(intent: SessionUiIntent.Close) { SessionUiEffect.Closed.send() }
}

@Composable
fun SessionScreen() = Stateful<SessionViewModel> {
    val state by uiState()
    OnUiEffect { effect -> … }
    DialogUiSubstate<SessionUiSubstate.ConfirmClose> { … }
}
```

Para leer el paquete hará falta un token de GitHub con `read:packages`, en
`~/.gradle/gradle.properties` (`gucodero.gpr.user`, `gucodero.gpr.token`) o en las variables `GITHUB_ACTOR` /
`GITHUB_TOKEN` del CI. Nunca en el repo.

---

## Decisiones de diseño

Las de `kore` ya están en el código y en su KDoc; las de la capa de Compose se aplicarán en la fase 3.

| Tema | Decisión |
|---|---|
| Telemetría | Kore no instrumenta nada: el despacho generado llamará directamente a la `@Action`. |
| Hilos | El ViewModel vive en el `main` de su `DispatcherProvider`, también en la app: el hilo principal. Desde cualquier hilo: enviar intents, leer y observar (estado, substates, carga, efectos, `pendingWork`), `AppSignal` y `UncaughtIntentErrors`. Todo lo demás, en `main`, y por eso no se sincroniza. La regla está en el KDoc de `KoreViewModel`. |
| Dispatchers | `DispatcherProvider` / `KoreDispatchers.provider` es la única fuente del dispatcher del ViewModel: el scope, los substates temporizados, `singleJobHandler()` y los intents. En la app es `PlatformDispatchers`. Deja a un test poner dispatchers de test sin `Dispatchers.setMain`, porque con ellos instalados Kore no toca `Dispatchers.Main`: uno sin confinar en `main` y en `default` ejecuta cada intent de inmediato, y dos distintos dejan ver en cuál corre cada cosa. `runKoreTest` (`kore-test`) instala uno con el reloj de `runTest`. |
| Scope del ViewModel | `KoreViewModel` le pasa su scope a `ViewModel(scope)`, así que fuera de la clase es el `viewModelScope` de androidx. |
| Intents | El runtime lanza una corrutina por intent, en el orden en que llegan: ninguno cancela ni espera a otro. Al cancelarse el scope, los intents que siguen en la cola se descartan sin ejecutarse. |
| Estado | Vive en memoria, igual que `isInitialized`: no sobrevive a la muerte del proceso. El `SavedStateHandle` solo le da a `defaultUiState` los argumentos de la navegación. Persistir el estado exigiría una cota o un serializador para `UiState`. |
| `setUiState { }` | Delega en `updateUiState`: el reductor puede correr más de una vez, así que debe ser puro y no puede suspender. Lo que hay que esperar se calcula antes (`val items = repo.load(); setUiState { copy(items = items) }`). |
| Substates derivados | `deriveUiSubstate` los vuelve a evaluar solo cuando el estado cambia (por `equals`), entre por donde entre el cambio: `setUiState(valor)`, `compareAndSetUiState`, `updateUiState { }` o `setUiState { }`. Asignar un estado igual al actual no los vuelve a evaluar. |
| Substates temporizados | Habilitar con tiempo un substate ya habilitado toma el valor nuevo y reinicia el reloj. Cerrarlo, reemplazarlo, habilitarlo sin tiempo o desactivar todos cancela su temporizador pendiente. |
| Errores no atrapados | Sin `install`, Kore imprime la traza de cada error con `printStackTrace()`. `UncaughtIntentErrors.install { error -> … }` reemplaza ese registro por la función de la app (un reporte de fallos, un log) y `uninstall` vuelve al de por defecto. Con `collect` la UI puede mostrarlos: es *conflated* (un `collect` tardío recibe solo el último error) y cada error va a un solo collector. |
| `AppSignal` | Una difusión sin replay: cada señal llega a todos los oyentes suscritos cuando se envía, una señal sin oyentes se descarta y un error del listener va a `UncaughtIntentErrors` sin cortar la escucha. |
| `ResourceState` | Las variantes se comparan por valor (`data class`). `Error` es `(data, error, cause)`: los datos previos, el mensaje para la UI y la excepción que lo causó, que se compara por identidad. |
| Trabajo en curso | `PendingWork` / `PendingWorkOwner` cuentan los intents en curso del ViewModel. Solo los cuenta el runtime (`begin` y `end` son internos), y nada espera por ellos en la app: los tests lo esperan con `awaitIdle(viewModel)` de `kore-test`. |
| API interna | Lo que solo usan el código generado, `kore-compose` y los tests lleva `@KoreInternalApi` y pide `@OptIn(KoreInternalApi::class)`. |
| Diseño visual | Kore no traerá tema ni componentes propios. `SnackbarHostUiSubstate` recibirá el composable del snackbar como parámetro y `ScreenPreview` no aplicará tema: lo envuelve la app. |
| Tamaño de ventana | `FlexModalUiSubstate` usará `BoxWithConstraints`, con el ancho de corte como parámetro. |
| Textos | Sin recursos en Kore: los textos los pasa la app. |
| Inyección | Koin: `Stateful` obtendrá el ViewModel con `koinViewModel()`. |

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
2. **`kore-compiler`.** El procesador: los nombres del runtime en `KoreNames.kt`, tests JVM de la lógica pura
   (`IntentCoverage`, generadores) y un test que compila código real con KSP (por ejemplo con
   `kotlin-compile-testing` o compilando `samples/`). El código generado que llame a `bindKoreIntents` tiene que
   llevar `@OptIn(KoreInternalApi::class)`, o no compilará en el módulo de quien usa Kore (el opt-in es de nivel
   `ERROR`); `KoreNames.kt` nombrará `com.gucodero.kore.KoreInternalApi`.
3. **`kore-compose`.** `Stateful`, `StatefulScope`, los interactores (`state`, `intent`, `effect`, `substate`), el
   loader, `ScreenPreview` y `OnInit`. `OnInit` correrá la inicialización si `isInitialized` es `false` y después
   llamará a `markInitialized()` (no a `initialize`, que arranca el lector de intents); el arranque de las previews
   puede usar `initialize`. Todos piden `@OptIn(KoreInternalApi::class)`. Su documentación tiene que decir que,
   como `isInitialized` vive en memoria, tras recrear el proceso la inicialización vuelve a correr.
4. **`kore-ktorfit`.** `@Api`, los alias, `@KtorfitInstance` y la validación entre módulos (`@KoreManifest`).
5. **Ejemplo y documentación.** `samples/desktop` con dos módulos (app + feature) que ejercita todo lo anterior y
   compila en el CI. Documentación en `doc/`: la guía de uso de MVI con Kore, que enlaza
   [Testear un ViewModel](testear.md), y la referencia del procesador. Release `v0.1.0`.
6. **Usarlo en la app de sesiones de Claude.**

---

## Pendiente de decidir

- Si `samples/` vive en este repo o solo como test del procesador. Propuesta: en este repo, sin publicar.
