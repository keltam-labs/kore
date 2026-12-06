# Plan de Kore

Kore es un framework MVI para Kotlin Multiplatform y Compose Multiplatform, publicado en GitHub Packages. El
ViewModel declara qué función atiende cada intent con `@Action`, y un procesador KSP genera el despacho y el
registro en Koin.

El primer consumidor es la app de sesiones de Claude (Compose Multiplatform, Desktop).

---

## Decisiones tomadas

| Tema | Decisión |
|---|---|
| Repositorio | Uno solo, `gucodero/kore` (público), con varios artefactos que se publican juntos con la misma versión. El procesador genera código que llama al runtime: una versión de uno solo funciona con la misma del otro. |
| Alcance | Despacho de intents con `@Action`, registro en Koin, APIs de Ktorfit (artefacto aparte), `AppSignal` y `ResourceState`. **Sin** telemetría. |
| Plataformas | Android, iOS, Desktop (JVM) y Web (`js` y `wasmJs`). |
| Publicación | GitHub Packages (`https://maven.pkg.github.com/gucodero/kore`), con un tag `vX.Y.Z` en `main`. |
| Coordenadas | `com.gucodero.kore:<artefacto>:<versión>`; paquete raíz `com.gucodero.kore`. |
| Licencia | MIT ([`LICENSE`](../LICENSE)). |

### Conceptos

| Nombre | Qué es |
|---|---|
| `KoreViewModel` | El ViewModel base |
| `@KoreModel` | Marca un ViewModel para que Kore genere su despacho y su registro |
| `@Action` | Una función que atiende uno o varios intents |
| `@Kore` / `@KoreModule` | Puntos de entrada de la app y de cada módulo Gradle |
| `UiState` | Lo que se renderiza |
| `UiIntent` | UI → VM |
| `UiEffect` | VM → UI, de un solo disparo (navegar, resultados) |
| `UiSubstate` | Diálogos, bottom sheets, modales y snackbars conmutables |
| `GlobalUiSubstate` / `GlobalUiSubstateStore` | Substates que puede mostrar cualquier pantalla |
| `DialogUiSubstate`, `BottomSheetUiSubstate`, `ModalUiSubstate`, `FlexModalUiSubstate`, `SnackbarHostUiSubstate` | Cómo se dibuja cada substate |
| `bindKoreIntents` | El enganche del despacho generado |
| `Stateful`, `StatefulScope`, `ScreenPreview`, `OnInit` | La capa de Compose: la pantalla con su ViewModel y sus interactores |
| `AppSignal`, `ResourceState`, `LoaderHandler` | Señales entre pantallas, el estado de un recurso que se carga y la carga global |

En Compose, los interactores son `OnUiEffect { }`, `uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`,
`UiSubstateIsEnabled<T> { }`, `enableUiSubstate`, `disableUiSubstate<T>()` y `disableAllUiSubstates()`. En el
ViewModel, un substate se habilita con `E.enable()`.

---

## Artefactos

```
gucodero/kore
├── kore-compiler/   JVM: procesador KSP2 + KotlinPoet
├── kore/            KMP: anotaciones + runtime MVI (sin Compose)
├── kore-compose/    KMP + Compose Multiplatform: la capa de UI
├── kore-ktorfit/    KMP: @Api y @KtorfitInstance
├── samples/desktop/ app de ejemplo, compila con Kore en el CI (no se publica)
├── build-logic/     convention plugins (KMP, publicación)
└── doc/             documentación en español
```

| Artefacto | Contenido | Depende de |
|---|---|---|
| `kore` | Las anotaciones; `KoreViewModel`; los handlers de estado, intents, efectos, substates y carga; `AppSignal`, `SingleJobHandler` y `ResourceState` | `kotlinx-coroutines-core`, `lifecycle-viewmodel` y `lifecycle-viewmodel-savedstate` (JetBrains, KMP), `koin-core` y `koin-core-viewmodel` (`api`: el código generado los usa) |
| `kore-compose` | `Stateful`, sus interactores, los componentes de cada substate, el loader, `ScreenPreview` y `OnInit` | `kore`, Compose Multiplatform (`runtime`, `foundation`, `material3`, `ui`), `lifecycle-runtime-compose`, `koin-compose-viewmodel` |
| `kore-ktorfit` | `@Api` y `@KtorfitInstance` | `ktorfit-lib` (`api`) |
| `kore-compiler` | El procesador KSP | `symbol-processing-api`, `kotlinpoet`, `kotlinpoet-ksp`. No depende de los otros artefactos: los nombra por su nombre calificado (`KoreNames.kt`) |

Las anotaciones van en `kore`, no en un artefacto propio: el que usa Kore siempre necesita el runtime,
y así son tres dependencias en vez de cuatro (`kore`, `kore-compose`, y el procesador en `ksp`).
`kore-ktorfit` es opcional: el procesador solo genera el registro de APIs si encuentra sus anotaciones.

### Cómo se usa (objetivo)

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

Para leer el paquete hace falta un token de GitHub con `read:packages`, en
`~/.gradle/gradle.properties` (`gucodero.gpr.user`, `gucodero.gpr.token`) o en las variables `GITHUB_ACTOR` /
`GITHUB_TOKEN` del CI. Nunca en el repo.

---

## Decisiones de diseño

| Tema | Decisión |
|---|---|
| Telemetría | Kore no instrumenta nada: el despacho generado llama directamente a la `@Action`. |
| Dispatchers | `DispatcherProvider` / `KoreDispatchers.provider`: es lo que deja a un test correr el ViewModel en un solo hilo. |
| Scope del ViewModel | `KoreViewModel` le pasa su scope a `ViewModel(scope)`, así que fuera de la clase es el `viewModelScope` de androidx. |
| Errores no atrapados | `UncaughtIntentErrors.install { error -> … }`: la app pasa la función que registra cada error. Con `collect` la UI puede mostrarlos. |
| `ResourceState.Error` | `(data, error, cause)`: el mensaje para la UI y la excepción que lo causó. |
| Trabajo en curso | `PendingWork` / `PendingWorkOwner` cuentan los intents en curso del ViewModel: los tests lo usan para esperar a que termine. |
| Diseño visual | Kore no trae tema ni componentes propios. `SnackbarHostUiSubstate` recibe el composable del snackbar como parámetro y `ScreenPreview` no aplica tema: lo envuelve la app. |
| Tamaño de ventana | `FlexModalUiSubstate` usa `BoxWithConstraints`, con el ancho de corte como parámetro. |
| Textos | Sin recursos en Kore: los textos los pasa la app. |
| Inyección | Koin: `Stateful` obtiene el ViewModel con `koinViewModel()`. |

---

## Fases

Cada fase es una rama y un PR a `main`; el mantenedor fusiona.

0. **Esqueleto.** Gradle con catálogo de versiones y `build-logic` (convention plugins: librería KMP con los
   seis targets, publicación a GitHub Packages). CI en GitHub Actions: `./gradlew build` en Linux, sin los targets de iOS (solo
   compilan en Mac); el release corre en macOS con todos. Una publicación `0.0.1` de prueba para comprobar que GitHub Packages resuelve desde
   otro proyecto. Versiones: las estables más recientes de Kotlin, KSP2, Compose Multiplatform, Koin y Ktorfit al
   empezar, fijadas en `gradle/libs.versions.toml`.
1. **`kore`.** Las anotaciones y el runtime, con sus tests (`KoreIntentBindingTest`, los de los handlers,
   `ResourceState`).
2. **`kore-compiler`.** El procesador: los nombres del runtime en `KoreNames.kt`, tests JVM de la lógica pura
   (`IntentCoverage`, generadores) y un test que compila código real con KSP (por ejemplo con
   `kotlin-compile-testing` o compilando `samples/`).
3. **`kore-compose`.** `Stateful`, `StatefulScope`, los interactores (`state`, `intent`, `effect`, `substate`), el
   loader, `ScreenPreview` y `OnInit`.
4. **`kore-ktorfit`.** `@Api`, los alias, `@KtorfitInstance` y la validación entre módulos (`@KoreManifest`).
5. **Ejemplo y documentación.** `samples/desktop` con dos módulos (app + feature) que ejercita todo lo anterior y
   compila en el CI. Documentación en `doc/`: la guía de uso de MVI con Kore y la referencia del procesador.
   Release `v0.1.0`.
6. **Usarlo en la app de sesiones de Claude.**

---

## Pendiente de decidir

- Si `samples/` vive en este repo o solo como test del procesador. Propuesta: en este repo, sin publicar.
