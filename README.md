<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="doc/assets/isotipo-oscuro.svg">
    <img src="doc/assets/isotipo.svg" alt="Kore" width="128">
  </picture>
</p>

# Kore

Framework MVI para Kotlin Multiplatform y Compose Multiplatform (Android, iOS, Desktop y Web), en camino a ser uno de
Clean Architecture: ver la [hoja de ruta](doc/hoja-de-ruta.md).

El objetivo: que el ViewModel declare con `@Action` qué función atiende cada intent y que un procesador KSP escriba
el código repetitivo de la capa de presentación, el despacho de cada intent a su `@Action` y el registro en Koin de
los ViewModels, las APIs de Ktorfit, los casos de uso, los repositorios, las fuentes de datos y las definiciones
sin capa.

## Estado

La versión actual es la `0.2.0`: los cambios de cada versión están en el [CHANGELOG](CHANGELOG.md) y los planes con
los que se construyó, en [`doc/plan.md`](doc/plan.md) y [`doc/plan-0.2.0.md`](doc/plan-0.2.0.md). Mientras la versión
sea `0.x`, una versión menor puede romper la API.

La documentación:

- [Usar Kore](doc/guia.md): una pantalla de punta a punta, del contrato MVI al registro en Koin.
- [El procesador](doc/procesador.md): qué genera y cada error `[Kore]` de compilación.
- [Testear un ViewModel](doc/testear.md), con `kore-test`.
- [La app de ejemplo](samples/desktop/README.md), de escritorio, que usa todo Kore y corre en el CI.
- [La hoja de ruta](doc/hoja-de-ruta.md): las anotaciones de capa, la comprobación de la estructura y la CLI.

| Artefacto | Estado | Qué trae |
|---|---|---|
| `com.gucodero.kore:kore` | Hecho, con tests (fase 1) | Las anotaciones (de presentación, de capa y de registro sin capa) y el runtime MVI: `KoreViewModel`, `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.gucodero.kore:kore-test` | Hecho, con tests (fase 1) | El soporte para testear un `KoreViewModel` en `commonTest`: `runKoreTest { }`, `awaitIdle`, `awaitCondition`, `collectUiEffects`. Trae `kotlinx-coroutines-test` como `api`. Se agrega en `commonTest`, no en `commonMain` |
| `com.gucodero.kore:kore-compiler` | Hecho, con tests (fase 2) | El procesador KSP: genera el despacho de cada intent a su `@Action` y el registro en Koin de los ViewModels, las capas y las definiciones sin capa, y comprueba sus reglas al compilar |
| `com.gucodero.kore:kore-compose` | Hecho, con tests (fase 3) | La capa de Compose: `Stateful<VM> { }` con sus interactores, `OnInit { }`, los componentes de cada substate (diálogo, bottom sheet, modal flexible, snackbars), los substates globales y `ScreenPreview` |
| `com.gucodero.kore:kore-ktorfit` | Hecho, con tests (fase 4) | `@Api` y `@KtorfitInstance`: el procesador registra en Koin las APIs de Ktorfit y sus instancias, y valida entre módulos que cada API tenga la suya. Es opcional |

## Requisitos

- **Kotlin** 2.5 o más nuevo (Kore se compila con Kotlin 2.5.0).
- **Targets:** Android (`minSdk` 24), iOS (`iosArm64` e `iosSimulatorArm64`; no hay target para los simuladores en
  Mac con Intel), Desktop (JVM) y Web (`js` y `wasmJs`, solo navegador).
- **JDK 17** o más nuevo en JVM y Android: es el nivel de bytecode de los artefactos.
- **Dependencias que trae como `api`**, así que fijan la versión mínima en quien lo usa: `kotlinx-coroutines-core`
  1.11.0, `lifecycle-viewmodel` y `lifecycle-viewmodel-savedstate` 2.11.0 (los de JetBrains, KMP) y Koin 4.2.2
  (`koin-core` y `koin-core-viewmodel`). `kore-compose` suma Compose Multiplatform 1.13.0 (`runtime` y `ui`) y
  `koin-compose-viewmodel` 4.2.2, y `kore-ktorfit`, `ktorfit-lib` 2.7.5.

## Usarlo

Los artefactos están en el GitHub Packages de este repo. Para probar un cambio de Kore en otro proyecto sin
publicarlo, se publica en el `~/.m2` local con `./gradlew publishToMavenLocal` y el proyecto lo pide con
`mavenLocal()` y la versión `0.0.0-local`.

Aunque el repo es público, GitHub Packages pide un token de GitHub con `read:packages` para descargar paquetes
de Maven. En local va en `~/.gradle/gradle.properties`, nunca en el repo:

```properties
gucodero.gpr.user=<tu usuario de GitHub>
gucodero.gpr.token=<token con read:packages>
```

```kotlin
// settings.gradle.kts
// En GitHub Actions las credenciales salen del entorno del job; fuera de él, de ~/.gradle/gradle.properties.
val enGitHubActions = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"

dependencyResolutionManagement {
    repositories {
        maven("https://maven.pkg.github.com/gucodero/kore") {
            credentials {
                username = if (enGitHubActions) {
                    providers.environmentVariable("GITHUB_ACTOR").orNull
                } else {
                    providers.gradleProperty("gucodero.gpr.user").orNull
                }
                password = if (enGitHubActions) {
                    providers.environmentVariable("GITHUB_TOKEN").orNull
                } else {
                    providers.gradleProperty("gucodero.gpr.token").orNull
                }
            }
            content { includeGroup("com.gucodero.kore") }
        }
    }
}
```

En GitHub Actions, `GITHUB_ACTOR` ya está definida, y basta con pasar `GITHUB_TOKEN` en el `env` del paso de Gradle
con un token que tenga `read:packages`. Las credenciales salen de una sola fuente, sin mezclar: así un `GITHUB_TOKEN`
de otra cuenta exportado en la terminal no se usa en local.

Los artefactos de Kore se publican juntos y con la misma versión: el código que genera `kore-compiler` llama al
runtime de esa misma versión. Conviene declararlos con una sola versión en el catálogo (`kore = "0.2.0"` y cada
librería con `version.ref = "kore"`), así Dependabot o Renovate los suben juntos. Un error de compilación dentro de
un archivo generado suele querer decir que las versiones no coinciden.

### El procesador

`kore-compiler` corre una sola vez por módulo Gradle, sobre `commonMain` (`kspCommonMainMetadata`), y lo que genera
lo ven todos los targets. Hacen falta el directorio del código generado en `commonMain` y que lo que lee esas fuentes
espere a KSP:

```kotlin
// build.gradle.kts de un módulo con ViewModels
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    id("com.google.devtools.ksp")
}

kotlin {
    sourceSets.commonMain {
        kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        dependencies {
            implementation(libs.kore)
        }
    }
}

dependencies {
    add("kspCommonMainMetadata", libs.kore.compiler)
}

// Cada compilación de Kotlin, y las tareas de KSP de cada target, esperan al código generado.
tasks.configureEach {
    if (name != "kspCommonMainKotlinMetadata" && (this is KotlinCompilationTask<*> || name.startsWith("ksp"))) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}
```

Cada módulo Gradle con definiciones que registra Kore tiene un punto de entrada: una clase con `@KoreModule` en
una feature, o con `@Kore` en la app, que lista los `@KoreModule` de sus features. Kore genera
`<Entrada>.koinModule` en cada feature y `<Entrada>.koinModules` en la app, con el suyo y el de cada feature:
`startKoin { modules(AppKore().koinModules) }`.
Las reglas de cada anotación están en su KDoc, y lo que no las cumple hace fallar la compilación con un error
`[Kore]` sobre el símbolo que lo causa: la lista completa, con lo que genera el procesador, está en
[El procesador](doc/procesador.md). Los módulos de [`fixtures/`](fixtures/README.md) usan esta misma configuración;
los de la [app de ejemplo](samples/desktop/README.md), que son JVM, ponen el procesador en `ksp(...)`.

Lo que conviene saber del runtime:

- **Escritorio.** En Desktop (JVM), `kore` trae `kotlinx-coroutines-swing` en tiempo de ejecución, así que
  `Dispatchers.Main` es el hilo de eventos de Swing, el de Compose Desktop, y la app no tiene que agregarlo. Una app
  JVM que quiera otro `Dispatchers.Main` tiene que excluir esa dependencia.
- **Hilos.** El ViewModel vive en el `main` de su `DispatcherProvider` (el hilo principal, en la app). Los intents se
  pueden enviar y el estado leer desde cualquier hilo; cambiar el estado o los substates va en `main`. La regla
  completa está en el KDoc de `KoreViewModel`.
- **`setUiState { }`.** El reductor puede correr más de una vez: debe ser puro y no puede suspender. Lo que hay que
  esperar se calcula antes: `val items = repository.load(); setUiState { copy(items = items) }`.
- **Errores no atrapados.** Un error que se escapa de una `@Action` no tumba la app: el runtime lo atrapa y, por
  defecto, imprime su traza. `UncaughtIntentErrors.install { }` es opcional: sirve para mandarlos a un reporte de
  fallos o a un log propio. Una `CancellationException` que no viene de cancelar el intent (la de un `withTimeout`
  que vence dentro de la acción) también se reporta; la cancelación del intent, no. Para mostrarlos en la UI,
  `UncaughtIntentErrors.collect { }` se llama en un solo lugar, la raíz de la UI: cada error llega a un solo
  colector.
- **Efectos.** Se atienden de a uno y en el orden en que se enviaron: un manejador que suspende (una navegación)
  demora al siguiente, pero no lo cancela. Lo que se reemplaza al llegar algo nuevo (un diálogo, un snackbar) es un
  `UiSubstate`. Se guardan hasta 64 efectos sin recibir; con más, el nuevo se descarta y el descarte llega a
  `UncaughtIntentErrors`.

Para probar los ViewModels está `com.gucodero.kore:kore-test`. `runKoreTest { }` instala en
`KoreDispatchers.provider` un dispatcher de test en `main`, y con él Kore no toca `Dispatchers.Main`, así que no hace
falta `Dispatchers.setMain`. El test conecta el despacho con `bindKoreIntents` y la función que genera Kore para
cada `@KoreModel` (`dispatch<ViewModel>Intent`): sin él, los intents esperan sin atenderse. Kore avisa una vez en
`UncaughtIntentErrors` a los 5 segundos del primer intent y el mensaje de `awaitIdle` sugiere esa causa.
La guía está en [Testear un ViewModel](doc/testear.md).

### La capa de Compose

`kore-compose` une cada pantalla con su ViewModel. `Stateful<VM> { }` lo pide a Koin con `koinViewModel()` y, dentro,
están los interactores: `uiState()`, `execUiIntent(intent)`, `OnUiEffect { }`, `isLoading()`, los de los substates
(`uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`, `UiSubstateIsEnabled<T> { }`, `enableUiSubstate`,
`disableUiSubstate<T>()`, `disableAllUiSubstates()`) y `OnInit { }`, que corre una sola vez por ViewModel:

```kotlin
@Composable
fun SessionScreen() = Stateful<SessionViewModel> {
    val state by uiState()
    OnInit { execUiIntent(SessionUiIntent.Initialization) }
    OnUiEffect { effect -> if (effect is SessionUiEffect.Closed) navigator.back() }
    DialogUiSubstate<SessionUiSubstate.ConfirmClose> { ConfirmCloseDialog(onClose = ::dismiss) }
    SessionContent(state, onClose = { execUiIntent(SessionUiIntent.Close) })
}
```

- **Substates.** `DialogUiSubstate`, `BottomSheetUiSubstate` y `FlexModalUiSubstate` (diálogo en una ventana ancha,
  bottom sheet en una angosta) abren su contenido mientras el substate está habilitado y lo cierran con `dismiss()`;
  `ModalUiSubstate` es la base, y dibuja donde se declara. `SnackbarHostUiSubstate` va en el `snackbarHost` de un
  `Scaffold`: encola los snackbars y los muestra de a uno. Kore no trae tema ni componentes visuales: el contenido de
  cada uno, el snackbar incluido, lo pone la app.
- **Substates globales.** `GlobalUiSubstate(substates = { … }) { … }` en la raíz de la UI declara una vez cómo se
  dibujan los substates que puede mostrar cualquier pantalla (un error, una sesión vencida). Cada `Stateful` los
  dibuja con su ViewModel, que los habilita sobre sí mismo como cualquier otro: `ErrorDialog(message).enable()`.
- **Previews.** `ScreenPreview(uiState, substates = { … }, intents = { … }) { SessionScreen() }` dibuja la pantalla
  sin ViewModel ni Koin: el estado y los substates salen de la preview, y cada intent hace lo que la preview declara
  para su clase. No aplica tema, `OnInit` no corre y `OnUiEffect` no recibe nada.
- **`OnInit` tras recrear el proceso.** La marca de «inicializado» vive en memoria, igual que el estado: si el sistema
  recrea el proceso, la inicialización vuelve a correr con el ViewModel nuevo.

### Ktorfit

Con `kore-ktorfit`, el procesador registra en Koin las interfaces de Ktorfit y los `Ktorfit` que las crean. El
módulo que declara una `@Api` corre también el procesador de Ktorfit, en la misma tarea de KSP, porque el registro
llama a la función `create<Interfaz>()` que Ktorfit genera:

```kotlin
// build.gradle.kts, además de lo de «El procesador»
kotlin.sourceSets.commonMain.dependencies {
    implementation(libs.kore.ktorfit)
}

dependencies {
    add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", libs.ktorfit.ksp)
}
```

```kotlin
@KtorfitInstance                                   // la instancia por defecto, en la app o en una feature
fun apiKtorfit(httpClient: HttpClient): Ktorfit =  // sus parámetros se piden a Koin
    ktorfit { baseUrl(API_URL); httpClient(httpClient) }

@KtorfitInstance(name = AUTH_KTORFIT)
fun authKtorfit(httpClient: HttpClient): Ktorfit = ktorfit { baseUrl(AUTH_URL); httpClient(httpClient) }

@Api                                               // single<NotesApi> { get<Ktorfit>().createNotesApi() }
interface NotesApi { @GET("notes") suspend fun notes(): List<Note> }

@Api(ktorfit = AUTH_KTORFIT)
annotation class AuthApi                           // un alias: lleva la instancia, y puede vivir en otro módulo

@AuthApi
interface SessionApi { … }
```

Una `@Api` puede usar una instancia declarada en otra feature o en la app. Cada feature anota en su manifiesto las
instancias que declara y las que piden sus APIs (`@KtorfitManifest`, que genera Kore), y la app valida todo junto al
compilar: que cada API encuentre su instancia y que ningún nombre se declare dos veces. Si una feature usa
`kore-ktorfit`, la app también lo necesita para leer esos manifiestos.

Los tests de `js` y `wasmJs` en el navegador de un módulo que trae Ktor necesitan un ajuste de karma: kotlinx-io,
que llega con Ktor, deja un `import.meta` que el navegador no acepta en el bundle de los tests. El que usan los
módulos de prueba está en [`fixtures/app/karma.config.d`](fixtures/app/karma.config.d/import-meta.js).

## Desarrollo

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el job rápido del CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal() (versión 0.0.0-local)
```

`kore.ios` solo acepta `true` (o sin definir) y `false`: cualquier otro valor (`ture`, `1`) hace fallar el build al
configurar, para que no apague iOS en silencio.

Lo que hace falta en la máquina:

- **Un JDK 17 o más nuevo** para arrancar `gradlew` (por ejemplo Temurin, o el JBR que trae Android Studio). El JDK
  17 de las toolchains lo baja Gradle si falta. La versión de Java vive en `KORE_JVM_TOOLCHAIN`, en `build-logic`, y
  se repite en `ci.yml` y `release.yml`.
- **El Android SDK** con la plataforma de `compileSdk` (37), indicado con `ANDROID_HOME` o con `sdk.dir` en
  `local.properties` (que no se versiona).
- **Chrome o Chromium** para los tests de `js` y `wasmJs`, que corren en el navegador (con `CHROME_BIN` si no está
  en la ruta por defecto).
- **Xcode**, solo en macOS, para los targets de iOS.

Los tests de `commonTest` corren en Desktop (JVM), en los tests de host de Android (`testAndroidHostTest`: en la
JVM, sin Robolectric, contra la variante Android de Kore), en `js` y `wasmJs` y, en macOS, en iOS. Los de host de
Android no ejercitan el `Looper` ni el `Dispatchers.Main` de Android. Los tests de `kore-compose` que dibujan Compose
(`runComposeUiTest`) están en `desktopTest` y corren solo en Desktop.

Al subir Kotlin, Compose o cualquier dependencia con parte npm, los `yarn.lock` de `kotlin-js-store/` dejan de
coincidir y el build de `js` y `wasmJs` falla hasta regenerarlos:
`./gradlew kotlinUpgradeYarnLock kotlinWasmUpgradeYarnLock`, y se versiona lo que cambie en `kotlin-js-store/`.

El [CI](.github/workflows/ci.yml) corre en cada PR, en cada push a `main` y a mano (*Run workflow*), con dos
jobs: `build`, en Linux y sin iOS, que es la verificación rápida, y `build-macos`, que compila y prueba todos los
targets, iOS incluido, como el release. Así un fallo de iOS aparece antes de poner el tag. `build` también corre
`publishToMavenLocal` y comprueba que quedaron el POM y el `.module` de los cinco artefactos en el `~/.m2` del
runner, para que un error al generar la publicación tampoco espere al tag. Ese paso también falla si un POM trae la
descripción genérica: cada módulo publicado necesita su propio `description = "..."` en su `build.gradle.kts`. Si
un job falla, los reportes de tests quedan como artefacto `reportes-tests-<job>` durante 7 días, en la pestaña
*Summary* del run; el release hace lo mismo.

[Dependabot](.github/dependabot.yml) propone las subidas una vez al mes: las acciones de los workflows en un PR, y
las dependencias de Gradle con Kotlin, KSP, Compose Multiplatform, AGP, el wrapper de Gradle y foojay juntos en otro.
El PR que sube Kotlin va a fallar en el CI hasta regenerar los `yarn.lock` (ver arriba), en su misma rama.
`gradle/actions/setup-gradle` queda fijado en la v5: desde la v6 su caché es un componente propietario con sus
propios términos de uso, así que pasar a la v6 es aceptarlos y se decide a mano (Dependabot no propone ese salto).

### Publicar una versión

Un tag `vX.Y.Z` sobre un commit de `main` publica todos los artefactos con la versión `X.Y.Z`
([`release.yml`](.github/workflows/release.yml), en macOS para incluir iOS). Antes de cada tag se añade al
[CHANGELOG](CHANGELOG.md) la sección de la versión, con la fecha, en un PR a `main`: lo que estaba en «Sin publicar»
pasa a `## [X.Y.Z] - AAAA-MM-DD`, y se actualizan los enlaces del final. El tag se pone anotado, desde `main` al día:

```bash
git switch main && git pull --ff-only && git tag -a vX.Y.Z -m "Kore X.Y.Z" && git push origin vX.Y.Z
```

El workflow falla antes de compilar si el tag no tiene exactamente la forma `vX.Y.Z` (sin sufijos como `-rc1`) o
si su commit no está en `main`; en ese caso no se publica nada y basta con borrar el tag
(`git push origin :refs/tags/vX.Y.Z && git tag -d vX.Y.Z`).

Cuando el release termina, se crea a mano el GitHub Release del tag, con la sección del CHANGELOG como descripción
(`release.yml` solo tiene permiso de lectura sobre el repo, así que no lo crea):
`gh release create vX.Y.Z --title "Kore X.Y.Z" --notes-file <la sección>`.

Corre un release a la vez, y el que está subiendo no se cancela. GitHub deja uno solo en espera: si se empujan dos
tags mientras otro sube, el que esperaba se cancela y hay que relanzarlo.

`./gradlew publish` (las tareas `PublishToMavenRepository`) se niega a subir nada si faltan las credenciales, si
`kore.version` no tiene la forma `X.Y.Z` o si `kore.ios=false`. Las credenciales salen de una sola fuente: en GitHub
Actions, de `GITHUB_ACTOR` y `GITHUB_TOKEN`; fuera de él, de `gucodero.gpr.user` y `gucodero.gpr.token` en
`~/.gradle/gradle.properties`. `build` y `publishToMavenLocal` no pasan por esas tareas y siguen sin pedir nada.

El release compila y prueba todo antes de subir el primer artefacto, pero la subida no es atómica: si falla a
mitad (por ejemplo, por la red), quedan unos artefactos con la versión `X.Y.Z` y otros sin ella. GitHub Packages
no deja volver a subir una versión que ya existe, así que «Re-run failed jobs» falla en el primer artefacto que
ya subió. Hay dos salidas:

- Borrar en GitHub Packages la versión `X.Y.Z` de cada paquete que alcanzó a subir (en la página del paquete,
  *Package settings* › *Manage versions*) y volver a correr el workflow.
- Dejar ese número y publicar la siguiente versión, `vX.Y.(Z+1)`, desde el mismo commit.

## Licencia

[MIT](LICENSE). El isotipo ([claro](doc/assets/isotipo.svg) y [oscuro](doc/assets/isotipo-oscuro.svg)) es parte del
repo y tiene la misma licencia.
