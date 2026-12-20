<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="doc/assets/isotipo-oscuro.svg">
    <img src="doc/assets/isotipo.svg" alt="Kore" width="128">
  </picture>
</p>

# Kore

[English](README.md)

**Guía interactiva con un tutorial paso a paso** · <https://docs.keltam.com/kore/es/>

Framework MVI para Kotlin Multiplatform y Compose Multiplatform (Android, iOS, Desktop y Web), con generación de registros para
dominio y datos. Consulta la [hoja de ruta](doc/roadmap.es.md).

El ViewModel declara con `@Action` qué función atiende cada intent y el procesador KSP genera
el código repetitivo de la capa de presentación, el despacho de cada intent a su `@Action` y el registro en Koin de
los ViewModels, los casos de uso, los repositorios, las fuentes de datos y las definiciones
sin capa.

Kore conecta rutas tipadas con pantallas y permite navegar desde las acciones del ViewModel.
Consulta la [guía de Navegación](https://docs.keltam.com/kore/es/guides/navigation/).

## Estado

Esta documentación corresponde a **Kore 0.3.0**. Consulta el [CHANGELOG](CHANGELOG.es.md).

### Documentación

El inglés es la fuente de estos documentos del repositorio. Cada traducción al español usa el mismo
nombre con el sufijo `.es.md`. Consulta el [glosario](doc/glossary.md) para ver los términos en ambos idiomas.

- [Usar Kore](doc/guide.es.md): una pantalla de punta a punta, del contrato MVI al registro en Koin.
- [El procesador](doc/processor.es.md): qué genera y cada error `[Kore]` de compilación.
- [Deep links](site/src/content/docs/es/guides/deep-links.md) para abrir pantallas desde URLs en Android, iOS, Desktop y Web.
- [MCP de desarrollo](site/src/content/docs/es/guides/mcp.md) para consultar el proyecto y operar una app depurable.
- [Usar el driver](site/src/content/docs/es/guides/driver.md) para consultar y operar la app en proceso.
- [Integrar el agente](site/src/content/docs/es/guides/agent.md) para operar la app con un asistente embebido.
- [Montar el chat del agente](site/src/content/docs/es/guides/kore-agent-ui.md) con burbuja, panel o una UI propia.
- [Integrar voz](site/src/content/docs/es/guides/kore-speech.md) con el navegador o Whisper.
- [Pruebas unitarias, de UI y de integración](doc/testing.es.md), con `kore-test`.
- [La app de ejemplo](samples/desktop/README.es.md), de escritorio, que usa todo Kore y corre en el CI.
- [La hoja de ruta](doc/roadmap.es.md): la comprobación de la estructura y la CLI.

| Artefacto | Estado | Qué trae |
|---|---|---|
| `com.keltam.kore:kore-annotations` | Con tests | `@Action`, `UiIntent` y las anotaciones de capa, de registro en Koin, de navegación, de campos del Kore spec y del design system (`@KoreTheme` y `@OutsideTheme`) |
| `com.keltam.kore:kore-spec` | Con tests | Modelo tipado y serialización JSON del spec de Kore |
| `com.keltam.kore:kore` | Con tests | `@KoreModel`, `@Kore`, `@KoreModule`, `@KoreManifest`, la API de `kore-annotations` y el runtime MVI: `KoreViewModel`, `UiState`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.keltam.kore:kore-output` | Con tests | Resultados tipados con `Output<T, E>` para datos y errores de la app |
| `com.keltam.kore:kore-sync` | Con tests | Colas por clave para el código generado y su registro en Koin |
| `com.keltam.kore:kore-test` | Con tests | El soporte para testear un `KoreViewModel` en `commonTest`: `runKoreTest { }`, `awaitIdle`, `awaitCondition`, `collectUiEffects`. Incluye `fakeHttpClient` para pruebas HTTP sin red. Trae `kotlinx-coroutines-test` como `api`. Se agrega en `commonTest`, no en `commonMain` |
| `com.keltam.kore:kore-compiler` | Con tests | El procesador KSP: genera el despacho de cada intent a su `@Action` y el registro en Koin de los ViewModels, las capas y las definiciones sin capa, y comprueba sus reglas al compilar |
| `com.keltam.kore:kore-compose` | Con tests | La capa de Compose: `Stateful<VM> { }` con sus interactores, `OnInit { }`, los componentes de cada substate (diálogo, bottom sheet, modal flexible, snackbars), los substates globales y `ScreenPreview` |
| `com.keltam.kore:kore-navigation` | Con tests | Los destinos de `@KoreScreen`, los grafos y los hosts sobre Navigation Compose. |
| `com.keltam.kore:kore-driver` | Con tests | Consulta pantallas activas, despacha intents y opera la navegación de la app en proceso. Es opcional |
| `com.keltam.kore:kore-mcp` | Con tests | Puente de desarrollo entre la app depurable y `kore mcp` por WebSocket local. Es opcional |
| `com.keltam.kore:kore-agent` | Con tests | Agente embebido con permisos por herramienta y cliente de Claude. Es opcional |
| `com.keltam.kore:kore-agent-ui` | Con tests | ViewModel y componentes del chat en burbuja, panel o embebido, con confirmación por herramienta, dictado y modo voz. Es opcional |
| `com.keltam.kore:kore-speech` | Con tests | Dictado y turnos de voz multiplataforma. Reconocimiento integrado en Web con `KoreSpeech.recognizer()`. Para Android, iOS y Desktop, usa `kore-speech-whisper` |
| `com.keltam.kore:kore-speech-whisper` | Con tests | Backend opcional de reconocimiento local para Android, iOS y Desktop |
| `com.keltam.kore:kore-networking` | Con tests | Resultados tipados de red, llamadas HTTP y registro de clientes Ktor en Koin. Es opcional |
| `com.keltam.kore:kore-gradle-plugin` | Con tests | El plugin `com.keltam.kore` configura el runtime, KSP, el formato y E3. Agrega Mokkery a los tests de Kotlin Multiplatform, JVM y Android |
| `com.keltam.kore:kore-ktlint-rules` | Con tests | Reglas de formato de Kore para ktlint |
| `com.keltam.kore:kore-named-arguments` | Con tests | Plugin FIR para comprobar y migrar los argumentos nombrados (E3) |

## CLI

Con la suscripción tienes acceso de lectura al repositorio privado `keltam-labs/kore`, necesario
también para descargar los binarios de la CLI desde Releases. Para instalar con Go 1.26 o posterior,
marca primero el módulo como privado.

```sh
go env -w GOPRIVATE=github.com/keltam-labs/kore
```

Si ya tienes otros patrones en `GOPRIVATE`, consérvalos y agrega `github.com/keltam-labs/kore`
separado por comas. Puedes usar `github.com/keltam-labs/*` si también consumes otros módulos privados
de la misma organización.

Configura Git para autenticar en `github.com` por SSH, redirigiendo las URL HTTPS de GitHub a SSH,
o agrega un token con acceso de lectura a `~/.netrc`.

```sh
go install github.com/keltam-labs/kore/cli/cmd/kore@v0.3.0
kore init Notes --package com.example.notes --web
cd Notes
./gradlew spotlessCheck build
```

Usa `@Description` en la clase de la ruta para describir la pantalla, en la clase del intent
para indicar qué solicita y en sus propiedades para explicar los argumentos.
`kore docs` genera documentación y diagramas desde el Kore spec. `kore docs --check` comprueba
la salida en CI. `kore mcp` sirve el spec y el índice a un cliente MCP y se conecta a la app
depurable si habilitas el puente.

Consulta la [referencia de la CLI](https://docs.keltam.com/kore/es/reference/cli/).

## Requisitos

- **Kotlin** 2.5 o más nuevo para las bibliotecas. El comprobador E3 y su migración requieren Kotlin 2.5.x.
  Con otra versión, incluida la integrada en AGP, Kore omite E3 y avisa una vez por build.
  Si solicitas `koreNameArguments` con esa versión, la tarea falla.
- **Targets:** Android (`minSdk` 24), iOS (`iosArm64` e `iosSimulatorArm64`; no hay target para los simuladores en
  Mac con Intel), Desktop (JVM) y Web (`js` y `wasmJs`, solo navegador).
- **JDK 17** o más nuevo en JVM y Android para los artefactos base. El backend opcional
  `kore-speech-whisper` requiere Android API 26 y JVM 21.
- **Dependencias que trae como `api`**, así que fijan la versión mínima en quien lo usa: `kotlinx-coroutines-core`
  1.11.0, `lifecycle-viewmodel` y `lifecycle-viewmodel-savedstate` 2.11.0 (los de JetBrains, KMP) y Koin 4.2.2
  (`koin-core` y `koin-core-viewmodel`). `kore-compose` suma Compose Multiplatform 1.13.0 (`runtime` y `ui`) y
  `koin-compose-viewmodel` 4.2.2. `kore-networking` suma `ktor-client-core` 3.6.2 y
  `kotlinx-serialization-json` 1.11.0.

| Herramienta de pruebas | Versión | Compilaciones |
|---|---|---|
| Mokkery (`dev.mokkery`) | 3.7.0 con Kotlin 2.5.x | Tests de KMP (incluido `androidHostTest`), JVM y apps Android. |
| Compose UI Test | 1.13.0 | Pantallas y raíz de la app en `desktopTest` y pruebas JVM de escritorio. |
| Robolectric | 4.17 | Arranque de la app Android en `androidHostTest`, sobre la JVM. |

## Usarlo

La suscripción comercial incluye acceso de lectura al repositorio privado `keltam-labs/kore`.
Para descargar el plugin y los artefactos Maven, usa un *personal access token (classic)* con
`read:packages`, emitido por un usuario con acceso de lectura al repositorio. GitHub Packages
para Maven requiere un token clásico y rechaza los tokens *fine-grained*.

En local, guarda las credenciales en `~/.gradle/gradle.properties`.

```properties
keltam.gpr.user=<tu usuario de GitHub>
keltam.gpr.token=<token con read:packages>
```

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        maven("https://maven.pkg.github.com/keltam-labs/kore") {
            credentials {
                if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
                    username = providers.environmentVariable("KORE_PACKAGES_USER").orNull
                    password = providers.environmentVariable("KORE_PACKAGES_TOKEN").orNull
                } else {
                    username = providers.gradleProperty("keltam.gpr.user").orNull
                    password = providers.gradleProperty("keltam.gpr.token").orNull
                }
            }
            content { includeGroup("com.keltam.kore") } // el marcador y el plugin
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.keltam.kore") version "0.3.0"
        id("com.google.devtools.ksp") version "2.3.15"
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://maven.pkg.github.com/keltam-labs/kore") {
            credentials {
                if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
                    username = providers.environmentVariable("KORE_PACKAGES_USER").orNull
                    password = providers.environmentVariable("KORE_PACKAGES_TOKEN").orNull
                } else {
                    username = providers.gradleProperty("keltam.gpr.user").orNull
                    password = providers.gradleProperty("keltam.gpr.token").orNull
                }
            }
            content { includeGroup("com.keltam.kore") }
        }
    }
}
```

### Configurar CI

En el repositorio de tu app, crea la variable `KORE_PACKAGES_USER` con el usuario de GitHub
y el secreto `KORE_PACKAGES_TOKEN` con su token clásico con `read:packages`. Pasa el par en el
paso de Gradle del workflow del cliente.

```yaml
- run: ./gradlew spotlessCheck build
  env:
    KORE_PACKAGES_USER: ${{ vars.KORE_PACKAGES_USER }}
    KORE_PACKAGES_TOKEN: ${{ secrets.KORE_PACKAGES_TOKEN }}
```

Gradle usa ambas variables cuando `GITHUB_ACTIONS` vale `true`. Fuera de Actions, toma
ambas credenciales de `~/.gradle/gradle.properties`. Para leer los paquetes privados de Kore
desde el repositorio de tu app se requiere el token clásico.

Para probar cambios locales de Kore, ejecuta `./gradlew publishToMavenLocal`, agrega
`mavenLocal()` en ambos bloques y usa la versión de desarrollo `0.0.0-local`.

Aplica Kore en cada módulo que declare registros. Este ejemplo configura una app JVM. Para un módulo
multiplataforma, aplica `org.jetbrains.kotlin.multiplatform` y configura sus targets.

```kotlin
// build.gradle.kts de la app
plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("com.google.devtools.ksp") apply false
    id("com.keltam.kore")
}

kore {
    app()
    packageName.set("com.example.notes")
    // compose()   // agrega kore-compose
    // networking() // habilita Ktor, las interfaces @RemoteDS y @DtoMapper
    // mocks = false // desactiva Mokkery en este módulo
    // testing()   // agrega kore-test a las dependencias de test
}
```

Con Kotlin 2.5.x, el plugin exige [argumentos nombrados](doc/style.es.md#e3--los-argumentos-siempre-van-nombrados) por defecto.
Para migrar por módulo, usa `kore { namedArguments = false }` en los que aún no estén listos.
Con Kotlin 2.5.x, corre `./gradlew koreNameArguments`, luego `./gradlew spotlessApply`, revisa los cambios
y vuelve a activar E3. Consulta la [referencia del plugin](site/src/content/docs/es/reference/plugin.mdx).

Kore aplica la versión de KSP que declares, y agrega `kore` y `kore-compiler` con la versión del plugin.
También agrega `kore-output` en todas las capas salvo Navigation y `kore-sync` donde configura KSP.
El plugin admite Kotlin JVM, Kotlin Multiplatform y apps Android con Kotlin integrado de AGP 9.
Si el módulo aplica `application` o `com.android.application`, Kore infiere `app()`. El paquete se toma de
`packageName`, del `namespace` de Android o del `group` de Gradle, en ese orden.

El plugin genera `KoreStart.kt` al sincronizar en multiplataforma y Android. En JVM, la importación genera
el archivo si el IDE ejecuta `prepareKotlinIdeaImport`. También puedes ejecutar `generateKoreStart` directamente.
KSP genera `koreModules` al compilar. Hasta entonces, el IDE puede marcar esa referencia dentro de
`KoreStart.kt` y aun así resolver tu llamada a `startKore()`.

```kotlin
import com.example.notes.startKore

fun main() {
    startKore()
}
```

En Android llama a `startKore()` en `Application.onCreate`. Para pasar el contexto de Android, agrega
`io.insert-koin:koin-android` y usa `androidContext`.

```kotlin
import android.app.Application
import com.example.notes.startKore
import org.koin.android.ext.koin.androidContext

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        startKore { androidContext(androidContext = this@App) }
    }
}
```

La [guía de proyectos multimódulo](doc/guide.es.md#proyectos-multimódulo) muestra las dependencias indirectas y cómo
excluir módulos. Consulta [El design system](doc/guide.es.md#el-design-system) para integrar y validar el tema.

### Resultados tipados

En dominio, un contrato de repositorio puede declarar sus datos y los errores de la app con `Output<T, E>`.
En la implementación con `@Repository`, sus funciones `suspend` corren en cola por defecto, salvo las
que devuelven `Flow` o un subtipo. Las anotaciones `@Concurrent`, `@QueueKey` y `@SharedQueue` ajustan esas colas.
[Reglas de los repositorios en cola](doc/processor.es.md#las-colas-de-los-repositorios).

```kotlin
import com.keltam.kore.output.Output

sealed interface NotesError {
    data object NotesUnavailable : NotesError
}

interface NotesRepository {
    suspend fun notes(): Output<List<Note>, NotesError>
}
```

### ViewModel del chat del agente

Agrega `com.keltam.kore:kore-agent-ui` a la app y registra tu `LlmClient` en Koin. Con
`kore { app() }`, Kore descubre el módulo del chat al compilar y `startKore { … }` lo carga
junto con los módulos de la app. Puedes registrar también un `AgentChatConfig`.

Si la app controla su propio arranque de Koin, importa
`com.keltam.kore.agent.ui.koinModule` y carga `modules(modules = AgentChatKore().koinModule)`
en su bloque `startKoin`. Si ese bloque carga también `koreModules` para conservar
los registros generados de la app, agrega
`kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` para cargar el chat una sola vez.

En una composición que permanezca montada junto a `KoreNavHost`, llama a
`rememberAgentChatOwner()` y pasa el resultado a `agentChatViewModel(owner = owner)`.
El chat conserva su sesión en memoria al cambiar de destino y al recrear la composición
con el mismo `LocalViewModelStoreOwner`, como al rotar la Activity en Android. Al
limpiarse el store de ese dueño se libera el ViewModel y se cancela el turno activo.
Al recrear el proceso se restaura el estado guardado disponible y comienza una sesión nueva.
Ambas funciones están en `com.keltam.kore.agent.ui`.

### Voz en el chat

El chat ofrece dictado y modo voz si el motor está disponible. Desactiva ambos con
`AgentChatConfig(voiceEnabled = false)` y configura el idioma con `voiceLanguageTag`
(BCP 47, `en` por defecto). Registra `single<SpeechRecognizer> { recognizer }` en Koin
para usar un backend propio como Whisper. Si falta ese registro, el chat usa
`KoreSpeech.recognizer()`, que incorpora el motor web cuando el navegador lo admite.

El dictado añade al final del borrador y conserva las ediciones de teclado.
El modo voz envía cada frase al terminar de hablar, conserva el borrador y queda en pausa
durante el turno, incluida la confirmación manual de herramientas. Cancelar, limpiar,
minimizar o cerrar el chat apaga la captura. Si montas tu propia interfaz, llama a
`AgentChatViewModel.onChatHidden()` desde el hilo de UI al ocultarla o desmontarla.

- **Android.** Declara `android.permission.RECORD_AUDIO` en el manifest de la app o
  comprueba que el manifest combinado lo incluya desde el backend. Con Whisper, crea
  `AndroidMicrophonePermission(activity = activity)` en `onCreate` y llama a `request()` desde una
  acción del usuario antes de enviar `StartDictation` o `EnableVoiceMode`.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en `Info.plist` y usa
  `IosMicrophonePermission.request()` antes de escuchar con Whisper. Incluye
  `NSSpeechRecognitionUsageDescription` y pide autorización de reconocimiento si el motor
  usa el framework Speech de Apple. Whisper usa el micrófono mediante AVFoundation.
- **Web.** El navegador solicita permiso al iniciar el reconocimiento y puede usar un
  servicio remoto. La entrada de texto sigue disponible si el motor o el permiso fallan.

Para solicitar el permiso desde el chat puedes sustituir el slot `input` de
`AgentChatScaffold` e interceptar los dos intents de inicio, o pedirlo desde un control de
la app antes de abrir el chat. Si la app delega el permiso a un motor propio, este debe
solicitarlo al abrir `SpeechRecognizer.listen` y emitir `SpeechError.PermissionDenied`
si se deniega.

### Configuración manual

Aplica KSP y declara `com.keltam.kore:kore` en `implementation` (JVM) o `commonMain` (multiplataforma).
Agrega `com.keltam.kore:kore-compiler` de la misma versión a `ksp` o `kspCommonMainMetadata`, respectivamente.
En los módulos con repositorios, agrega también `com.keltam.kore:kore-sync` de la misma versión
a `implementation` (JVM) o a las dependencias de `commonMain` (multiplataforma).
En multiplataforma agrega `build/generated/ksp/metadata/commonMain/kotlin` a las fuentes de `commonMain` y haz
que las compilaciones Kotlin y las demás tareas KSP dependan de `kspCommonMainKotlinMetadata`. Los
[módulos de prueba](fixtures/README.md) muestran esa configuración.

Pasa `kore.moduleId` en cada módulo y `kore.app=true` y `kore.package` en la app para que KSP genere `koreModules` y `startKore` al compilar.
Consulta las [opciones de KSP](doc/processor.es.md#opciones-de-ksp).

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

Kore aplica Mokkery por defecto con Kotlin 2.5.x. Con otra versión avisa una vez por build y lo omite.
Para los tests unitarios de apps con Kotlin integrado de AGP 9, declara
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` en el bloque `plugins` de la raíz.
El módulo `fixture` reúne los builders de modelos que comparten los tests de `data` y `ui`.
Los builders de `Params` y `Result` de cada caso de uso viven junto a su test en `commonTest` de `domain`.
Los tests usan ViewModels y casos de uso reales con mocks de las interfaces externas.

Para probar los ViewModels está `com.keltam.kore:kore-test`. `runKoreTest { }` instala en
`KoreDispatchers.provider` un dispatcher de test en `main`, y con él Kore no toca `Dispatchers.Main`, así que no hace
falta `Dispatchers.setMain`. El test conecta el despacho con `bindKoreIntents` y la función que genera Kore para
cada `@KoreModel` (`dispatch<ViewModel>Intent`): sin él, los intents esperan sin atenderse. Kore avisa una vez en
`UncaughtIntentErrors` a los 5 segundos del primer intent y el mensaje de `awaitIdle` sugiere esa causa.

En los proyectos de la CLI, `./gradlew desktopTest testAndroidHostTest` corre las pruebas comunes,
las pantallas reales con Compose y Mokkery, y la raíz Android con Robolectric. Las pruebas
`*RepositoryIntegrationTest` conectan el repositorio con el almacén real en memoria. Cuando no hay
repositorio, `*RemoteDSIntegrationTest` prueba la fuente generada y su mapper con `fakeHttpClient`.

La guía está en [Pruebas unitarias, de UI y de integración](doc/testing.es.md).

### La capa de Compose

Para cada `@KoreScreen`, KSP busca en el mismo paquete la clase `<X>ViewModel` con `@KoreModel`.
La función se llama `<X>Screen` también en diálogos y hojas, y usa `Stateful<XViewModel> { … }` sin recibir el ViewModel.

El `Stateful` de la pantalla usa el ViewModel de su entrada si coinciden el `ViewModelStoreOwner` y el tipo
solicitado, y cualquier otro `Stateful` pide el suyo a Koin.

Dentro están los interactores `uiState()`, `execUiIntent(intent = intent)`, `OnUiEffect { }`, `isLoading()`, los de los substates
(`uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`, `UiSubstateIsEnabled<T> { }`, `enableUiSubstate`,
`disableUiSubstate<T>()`, `disableAllUiSubstates()`) y `OnInit { }`, que corre una sola vez por ViewModel:

```kotlin
import com.example.session.SessionUiEffect as UiEffect
import com.example.session.SessionUiIntent as UiIntent
import com.example.session.SessionUiSubstate as UiSubstate

@KoreScreen(
    route = SessionRoute::class,
    deepLink = "session",
)
@Composable
fun SessionScreen() = Stateful<SessionViewModel> {
    val state by uiState()
    OnInit { execUiIntent(intent = UiIntent.Initialization) }
    OnUiEffect { effect ->
        if (effect is UiEffect.Closed) {
            navigator.back()
        }
    }
    DialogUiSubstate<UiSubstate.ConfirmClose> {
        ConfirmCloseDialog(onClose = ::dismiss)
    }
    SessionContent(
        state = state,
        onClose = { execUiIntent(intent = UiIntent.Close) },
    )
}
```

- **Substates.** `DialogUiSubstate`, `BottomSheetUiSubstate` y `FlexModalUiSubstate` (diálogo en una ventana ancha,
  bottom sheet en una angosta) abren su contenido mientras el substate está habilitado y lo cierran con `dismiss()`;
  `ModalUiSubstate` es la base, y dibuja donde se declara. `SnackbarHostUiSubstate` va en el `snackbarHost` de un
  `Scaffold`: encola los snackbars y los muestra de a uno. Kore no trae tema ni componentes visuales: el contenido de
  cada uno, el snackbar incluido, lo pone la app.
- **Substates globales.** `GlobalUiSubstate(substates = { … }) { … }` en la raíz de la UI declara una vez cómo se
  dibujan los substates que puede mostrar cualquier pantalla (un error, una sesión vencida). Cada `Stateful` los
  dibuja con su ViewModel, que los habilita sobre sí mismo como cualquier otro: `ErrorDialog(message = message).enable()`.
- **Previews.** `ScreenPreview(uiState = uiState) { SessionScreen() }` dibuja la pantalla
  sin ViewModel ni Koin: el estado y los substates salen de la preview, y cada intent hace lo que la preview declara
  para su clase. No aplica tema, `OnInit` no corre y `OnUiEffect` no recibe nada.
- **`OnInit` tras recrear el proceso.** La marca de «inicializado» vive en memoria, igual que el estado: si el sistema
  recrea el proceso, la inicialización vuelve a correr con el ViewModel nuevo.

### Fuentes de datos remotas

Activa `kore { networking() }` en los módulos que declaran interfaces `@RemoteDS` o funciones
`@HttpClientInstance`. Con configuración manual, agrega `kore-networking` de la misma versión que
`kore-compiler`. Configura un motor Ktor por plataforma y la conversión JSON en el cliente.

```kotlin
// Módulo de red
@HttpClientInstance
fun notesClient(): HttpClient = HttpClient {
    defaultRequest { url(urlString = "https://api.example.com/") }
    install(plugin = ContentNegotiation) { json() }
}

// Módulo de datos
@RemoteDS
interface NotesRemoteDS {
    @Get(path = "notes")
    suspend fun notes(): NetworkOutput<List<Note>>
}

data class Note(
    val id: Int,
    val text: String,
)

@Serializable
data class NoteDto(
    val id: Int,
    val text: String,
)

@DtoMapper
fun NoteDto.toNote(): Note = Note(
    id = id,
    text = text,
)
```

Kore genera la implementación y registra una fábrica de `NotesRemoteDS` en Koin. Las llamadas
devuelven `Output.Success` con los datos o `Output.Failure` con un `NetworkError`. Para elegir
un cliente con nombre, usa el mismo nombre en `@HttpClientInstance(name = "status")` y
`@RemoteDS(client = "status")`. La app valida los clientes en todos los módulos que carga.

El comando `kore new api profile Profile` genera la interfaz `@RemoteDS`, el modelo, el DTO y el mapper.
`<X>RemoteDSIntegrationTest` prueba el GET, el mapeo y un error HTTP con `fakeHttpClient`.
Consulta la [guía de clientes HTTP](doc/guide.es.md#6-clientes-http).

Los tests de `js` y `wasmJs` en el navegador de un módulo que trae Ktor necesitan un ajuste de Karma.
Kotlinx-io, que llega con Ktor, deja un `import.meta` que el navegador rechaza en el bundle de los tests.
Aplica el [ajuste de la guía de pruebas](https://docs.keltam.com/kore/es/guides/testing/#karma-y-ktor-en-web).

### Voz en Web

El navegador puede usar un servicio remoto para reconocer la voz. La app mantiene disponible la entrada de texto
cuando el reconocimiento de voz no está disponible.

### Dictado local con Whisper

Agrega `com.keltam.kore:kore-speech-whisper` en los source sets Android, iOS o Desktop.
Crea un reconocedor en el punto de entrada de cada plataforma e inyéctalo como `SpeechRecognizer`
en tu código compartido. Usa `KoreSpeechWhisper.recognizer(config = config)` en iOS y Desktop y
`KoreSpeechWhisper.recognizer` con los argumentos `context` y `config` en Android.

Conserva una instancia por app. Puedes llamar a `prepare { progress -> … }` al habilitar voz,
o dejar que `listen(languageTag = "en-US")` inicie la preparación y emita `SpeechEvent.Preparing`. El motor
usa el idioma base de cada etiqueta BCP 47. Cancelar la colección libera el micrófono y permite
que la descarga continúe. Usa `cancelPreparation()` para cancelar la descarga. La próxima
preparación reutiliza el archivo si coincide con el tamaño y el SHA-256.

`WhisperConfig` permite indicar un `WhisperModel` multilingüe con URL, tamaño y SHA-256,
y elegir un directorio privado de caché. Por defecto se descarga Small Q5_1 en Android e iOS
y Large V3 Turbo Q5_0 en Desktop. La caché usa el directorio de la app en los móviles
y el directorio de caché del usuario en Desktop. El audio se procesa localmente.

- **Android.** El manifest del backend declara `RECORD_AUDIO`. Crea
  `AndroidMicrophonePermission(activity = activity)` durante `onCreate` y llama a `request()` desde una
  acción del usuario antes de escuchar.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en el `Info.plist` de la app y pide acceso
  con `IosMicrophonePermission.request()`.
- **Desktop.** Whisper está disponible en macOS con Apple Silicon, Windows x64 y Linux x64.
  Para una app empaquetada en macOS, incluye `NSMicrophoneUsageDescription` y, si usa App Sandbox,
  habilita el entitlement de entrada de audio `com.apple.security.device.audio-input`.
  Si el sistema entrega silencio digital, la sesión informa `SpeechError.NoAudio`.

## Desarrollo

Consulta el [estilo de Kotlin](doc/style.es.md#configuración). Antes de enviar cambios, aplica el formato con
`./gradlew spotlessApply` y compruébalo con `./gradlew spotlessCheck`. Si cambias las reglas, corre también
`./gradlew :kore-gradle-plugin:kore-ktlint-rules:test`. El compilador comprueba los argumentos nombrados en producción y tests.
Para probar el checker o migrar llamadas, sigue el [procedimiento de E3](doc/style.es.md#migrar-argumentos-con-e3).

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el job rápido del CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal() (versión 0.0.0-local)
```

`kore.ios` solo acepta `true` (o sin definir) y `false`: cualquier otro valor (`ture`, `1`) hace fallar el build al
configurar, para que no apague iOS en silencio.

Lo que hace falta en la máquina:

- **Un JDK 21 o más nuevo** para arrancar `gradlew` (por ejemplo Temurin, o el JBR que trae Android Studio): lint de
  Android lo exige porque `kore-speech-whisper` apunta a Java 21. Los JDK 17 y 21 de las toolchains los baja Gradle si
  faltan. La versión de Java vive en `KORE_JVM_TOOLCHAIN`, en `build-logic`, y
  se repite en `ci.yml` y `release.yml`.
- **El Android SDK** con la plataforma de compilación `platforms;android-37.1`, indicado con `ANDROID_HOME` o con `sdk.dir` en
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

El [CI](.github/workflows/ci.yml) ejecuta `build` en Linux y sin iOS en cada PR, en cada push a
`main` y a mano. También corre `publishToMavenLocal` y comprueba los POM, los archivos `.module` y el
marcador del plugin. Cada módulo publicado necesita su propia descripción en `build.gradle.kts`.
El job `build-macos` corre solo por ejecución manual e incluye iOS. El release también prueba iOS.
El [workflow del sitio](.github/workflows/pages.yml) publica la guía desde `main` en el repositorio
público `keltam-labs/docs`, bajo `kore/`.

Si un job falla, los reportes de tests quedan como artefacto `test-reports-<job>` durante 7 días, en la pestaña
*Summary* del run; el release hace lo mismo.

[Dependabot](.github/dependabot.yml) propone las subidas una vez al mes: las acciones de los workflows en un PR, y
las dependencias de Gradle con Kotlin, KSP, Compose Multiplatform, AGP, el wrapper de Gradle y foojay juntos en otro.
El PR que sube Kotlin va a fallar en el CI hasta regenerar los `yarn.lock` (ver arriba), en su misma rama.
Mantén `gradle/actions/setup-gradle` fijado en la v5. Decide cualquier cambio de versión manualmente.

### Publicar una versión

Un tag `vX.Y.Z` sobre un commit de `main` publica todos los artefactos con la versión `X.Y.Z`
([`release.yml`](.github/workflows/release.yml), en macOS para incluir iOS). Antes de cada tag, agrega a las dos versiones del
[CHANGELOG](CHANGELOG.es.md) la sección `## [X.Y.Z] - AAAA-MM-DD` en un PR a `main`. Mueve los cambios de «Sin publicar» (`Unreleased` en inglés) a esa sección,
deja el apartado anterior vacío y actualiza los enlaces del final. En el mismo PR, sube `var version` en
`cli/cli.go` a `X.Y.Z`.
Crea el tag anotado sobre `main` al día.

```bash
git switch main && git pull --ff-only && git tag -a vX.Y.Z -m "Kore X.Y.Z" && git push origin vX.Y.Z
```

El workflow falla antes de compilar si el tag no tiene exactamente la forma `vX.Y.Z` (sin sufijos como `-rc1`) o
si su commit no está en `main` o si la versión de la CLI difiere de `X.Y.Z`. En esos casos no se
publica nada. Borra el tag
(`git push origin :refs/tags/vX.Y.Z && git tag -d vX.Y.Z`).

Cuando termina la publicación de los artefactos Gradle, el job de la CLI crea el GitHub Release si hace falta,
adjunta los binarios y publica `cli/vX.Y.Z` para `go install`. Al crear el release usa el título
`Kore X.Y.Z` y la sección correspondiente de `CHANGELOG.md` en inglés como notas. Si falta esa sección, el job falla
al intentar crear el release.

Corre un release a la vez, y el que está subiendo no se cancela. GitHub deja uno solo en espera: si se empujan dos
tags mientras otro sube, el que esperaba se cancela y hay que relanzarlo.

`./gradlew publish` (las tareas `PublishToMavenRepository`) se niega a subir nada si faltan las credenciales, si
`kore.version` no tiene la forma `X.Y.Z` o si `kore.ios=false`. Las credenciales salen de una sola fuente: en GitHub
Actions, de `GITHUB_ACTOR` y `GITHUB_TOKEN`; fuera de él, de `keltam.gpr.user` y `keltam.gpr.token` en
`~/.gradle/gradle.properties`. `build` y `publishToMavenLocal` no pasan por esas tareas y siguen sin pedir nada.

El release compila y prueba todo antes de subir el primer artefacto, pero la subida no es atómica: si falla a
mitad (por ejemplo, por la red), quedan unos artefactos con la versión `X.Y.Z` y otros sin ella. GitHub Packages
no deja volver a subir una versión que ya existe, así que «Re-run failed jobs» falla en el primer artefacto que
ya subió. Hay dos salidas:

- Borrar en GitHub Packages la versión `X.Y.Z` de cada paquete que alcanzó a subir (en la página del paquete,
  *Package settings* › *Manage versions*) y volver a correr el workflow.
- Saltar esa versión. En un nuevo commit en `main`, subir `var version` en `cli/cli.go` a la siguiente
  versión de parche y agregar la sección correspondiente en `CHANGELOG.md` y `CHANGELOG.es.md`.
  Después, crear el tag anotado `vX.Y.(Z+1)` sobre ese nuevo commit y subir el tag.

## Licencia comercial

Kore es software propietario. Su uso requiere una suscripción comercial que incluye actualizaciones y soporte.
Consulta la [licencia](LICENSE). Contacto hello@keltam.com.
