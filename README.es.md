<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="doc/assets/isotipo-oscuro.svg">
    <img src="doc/assets/isotipo.svg" alt="Kore" width="128">
  </picture>
</p>

# Kore

[English](README.md)

**Guía interactiva con un tutorial paso a paso** · <https://docs.keltam.com/kore/es/>

Kore es un framework MVI para Kotlin Multiplatform y Compose Multiplatform en Android, iOS,
Desktop y Web. En el ViewModel, marca con `@Action` la función que atiende cada intent.
El procesador KSP de Kore comprueba que cada intent tenga una sola acción y genera el código
que lo despacha.

Kore también genera los registros de Koin para los ViewModels, los casos de uso, los repositorios,
las fuentes de datos y las definiciones sin capa. Además, conecta las rutas tipadas con las pantallas
para que puedas navegar desde las acciones del ViewModel. Consulta la
[guía de navegación](https://docs.keltam.com/kore/es/guides/navigation/) y la [hoja de ruta](doc/roadmap.es.md).

## Estado

Esta documentación corresponde a **Kore 0.3.0**. Consulta el [CHANGELOG](CHANGELOG.es.md).

### Documentación

La versión de referencia está en inglés. En la raíz del repositorio y en `doc/`, busca los archivos
con el sufijo `.es.md` para leerlos en español. En el sitio, las páginas en español están en `es/`.
El [glosario](doc/glossary.md) reúne los términos en ambos idiomas.

- [Usa Kore](doc/guide.es.md) para crear una pantalla, desde el contrato MVI hasta el registro en Koin.
- [El procesador](doc/processor.es.md) explica qué código genera Kore y cómo corregir los errores de compilación `[Kore]`.
- [Abre pantallas con enlaces profundos](site/src/content/docs/es/guides/deep-links.md) desde una URL en Android, iOS, Desktop y Web.
- [Usa MCP durante el desarrollo](site/src/content/docs/es/guides/mcp.md) para consultar el proyecto y controlar una app depurable.
- [Usa el driver](site/src/content/docs/es/guides/driver.md) para inspeccionar y controlar la app desde su propio proceso.
- [Integra el agente](site/src/content/docs/es/guides/agent.md) para controlar la app con un asistente embebido.
- [Configura el chat del agente](site/src/content/docs/es/guides/kore-agent-ui.md) con una burbuja, un panel o tu propia interfaz.
- [Agrega reconocimiento de voz](site/src/content/docs/es/guides/kore-speech.md) con el navegador o Whisper.
- [Escribe pruebas unitarias, de interfaz y de integración](doc/testing.es.md) con `kore-test`.
- [La app de escritorio de ejemplo](samples/desktop/README.es.md) muestra cómo trabajan juntas las capas de Kore. CI la compila y la prueba.
- [La hoja de ruta](doc/roadmap.es.md) cubre la verificación de la estructura y la CLI.

| Artefacto | Estado | Contenido |
|---|---|---|
| `com.keltam.kore:kore-annotations` | Con pruebas | `@Action`, `UiIntent` y las anotaciones de capa, de registro en Koin, de navegación, de campos de la especificación de Kore y del sistema de diseño (`@KoreTheme` y `@OutsideTheme`) |
| `com.keltam.kore:kore-spec` | Con pruebas | Modelo tipado y serialización JSON de la especificación de Kore |
| `com.keltam.kore:kore` | Con pruebas | `@KoreModel`, `@Kore`, `@KoreModule`, `@KoreManifest`, la API de `kore-annotations` y el entorno de ejecución MVI con `KoreViewModel`, `UiState`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.keltam.kore:kore-output` | Con pruebas | Resultados tipados con `Output<T, E>` para datos y errores de la app |
| `com.keltam.kore:kore-sync` | Con pruebas | Colas por clave para el código generado y su registro en Koin |
| `com.keltam.kore:kore-test` | Con pruebas | `runKoreTest { }`, `awaitIdle`, `awaitCondition` y `collectUiEffects` para probar un `KoreViewModel`. Incluye `fakeHttpClient` para pruebas HTTP sin red y expone `kotlinx-coroutines-test` como `api`. Agrégalo solo a `commonTest` y déjalo fuera de `commonMain` |
| `com.keltam.kore:kore-compiler` | Con pruebas | Procesador KSP que comprueba las reglas al compilar y genera el código que despacha cada intent a su `@Action` y registra en Koin los ViewModels, las capas y las definiciones sin capa |
| `com.keltam.kore:kore-compose` | Con pruebas | `Stateful<VM> { }` con sus interactores, `OnInit { }`, componentes para subestados (diálogo, hoja inferior, modal flexible y snackbars), subestados globales y `ScreenPreview` |
| `com.keltam.kore:kore-navigation` | Con pruebas | Destinos con `@KoreScreen`, grafos y hosts de navegación basados en Navigation Compose |
| `com.keltam.kore:kore-driver` | Con pruebas | Driver opcional que se ejecuta dentro de la app, consulta las pantallas activas, despacha intents y controla la navegación |
| `com.keltam.kore:kore-mcp` | Con pruebas | Puente de desarrollo entre la app depurable y `kore mcp` por WebSocket local. Es opcional |
| `com.keltam.kore:kore-agent` | Con pruebas | Agente embebido con permisos por herramienta y cliente de Claude. Es opcional |
| `com.keltam.kore:kore-agent-ui` | Con pruebas | ViewModel y componentes opcionales para mostrar el chat en una burbuja, en un panel o dentro de otra interfaz. Incluyen confirmación por herramienta, dictado y modo de voz |
| `com.keltam.kore:kore-speech` | Con pruebas | Dictado y turnos de voz multiplataforma. Reconocimiento integrado en Web con `KoreSpeech.recognizer()`. Para Android, iOS y Desktop, usa `kore-speech-whisper` |
| `com.keltam.kore:kore-speech-whisper` | Con pruebas | Backend opcional de reconocimiento local para Android, iOS y Desktop |
| `com.keltam.kore:kore-networking` | Con pruebas | Resultados tipados de red, llamadas HTTP y registro de clientes Ktor en Koin. Es opcional |
| `com.keltam.kore:kore-gradle-plugin` | Con pruebas | El complemento `com.keltam.kore` configura las dependencias de ejecución, KSP, el formato y E3. Agrega Mokkery a las pruebas de Kotlin Multiplatform, JVM y Android |
| `com.keltam.kore:kore-ktlint-rules` | Con pruebas | Reglas de formato de Kore para ktlint |
| `com.keltam.kore:kore-named-arguments` | Con pruebas | Complemento FIR que comprueba los argumentos nombrados (E3) y genera el informe que usa `koreNameArguments` para insertar los nombres que faltan |

## CLI

Tu suscripción te da acceso de lectura al repositorio privado `keltam-labs/kore`. También necesitas
ese acceso para descargar los binarios de GitHub Releases. Para instalar la CLI con Go 1.26 o posterior,
marca el módulo como privado. Si tienes otros patrones en `GOPRIVATE`, agrega `github.com/keltam-labs/kore`
al final de la lista, separado por una coma. Usa este comando solo si la lista está vacía.

```sh
go env -w GOPRIVATE=github.com/keltam-labs/kore
```

Si usas otros módulos privados de la misma organización, puedes usar el patrón `github.com/keltam-labs/*`.
Para autenticarte en GitHub, configura Git para que reescriba las URL HTTPS de GitHub como URL SSH
o guarda un token con acceso de lectura en `~/.netrc`.

Antes de compilar, configura las credenciales de GitHub Packages como se explica en [Usarlo](#usarlo).
El ejemplo incluye los destinos web, así que necesitas Chrome o Chromium para las pruebas en el navegador.
Si no usas macOS, agrega `-Pkore.ios=false` al comando de Gradle.

```sh
go install github.com/keltam-labs/kore/cli/cmd/kore@v0.3.0
kore init Notes --package com.example.notes --web
cd Notes
./gradlew spotlessCheck build
```

Con `@Description` puedes describir la pantalla en la clase de la ruta, explicar qué hace cada intent
en su clase y documentar los argumentos en sus propiedades. Ejecuta `kore docs` para generar documentación
y diagramas a partir de la especificación de Kore. En CI, usa `kore docs --check` para detectar archivos
desactualizados. Con `kore mcp`, un cliente MCP puede consultar la especificación y el índice del proyecto.
Activa el puente en la app depurable para que el cliente pueda inspeccionarla y controlarla.

Consulta la [referencia de la CLI](https://docs.keltam.com/kore/es/reference/cli/).

## Requisitos

- **Gradle 9.6.0 o posterior** para aplicar el complemento `com.keltam.kore`.
- **Kotlin 2.5 o posterior** para las bibliotecas. La regla E3 y la tarea `koreNameArguments` requieren
  Kotlin 2.5.x. Si usas otra versión, incluida la que integra AGP, Kore omite E3 y te avisa una vez
  por compilación. Si ejecutas `koreNameArguments` con una versión incompatible, la tarea falla.
- **Plataformas compatibles.** Android (`minSdk` 24), iOS (`iosArm64` e `iosSimulatorArm64`, sin simuladores
  para Mac con Intel), Desktop (JVM) y Web (`js` y `wasmJs`, solo en el navegador).
- **JDK 17 o posterior** para los artefactos base en JVM y Android. El backend opcional
  `kore-speech-whisper` requiere Android API 26 y JVM 21.
- **Dependencias de la API.** Las dependencias que Kore expone como `api` fijan las versiones mínimas
  de tu proyecto. El módulo `kore` expone `kotlinx-coroutines-core` 1.11.0, `lifecycle-viewmodel` y
  `lifecycle-viewmodel-savedstate` 2.11.0 de JetBrains para KMP y Koin 4.2.2 (`koin-core` y
  `koin-core-viewmodel`). El módulo `kore-compose` agrega Compose Multiplatform 1.13.0 (`runtime` y `ui`)
  y `koin-compose-viewmodel` 4.2.2. El módulo `kore-networking` agrega `ktor-client-core` 3.6.2 y
  `kotlinx-serialization-json` 1.11.0.

| Herramienta de pruebas | Versión | Compilaciones |
|---|---|---|
| Mokkery (`dev.mokkery`) | 3.7.0 con Kotlin 2.5.x | Pruebas de KMP (incluido `androidHostTest`), JVM y apps Android. |
| Compose UI Test | 1.13.0 | Pantallas y raíz de la app en `desktopTest` y pruebas JVM de escritorio. |
| Robolectric | 4.17 | Arranque de la app Android en `androidHostTest`, sobre la JVM. |

## Usarlo

La suscripción comercial incluye acceso de lectura al repositorio privado `keltam-labs/kore`.
Para descargar el complemento y los artefactos Maven, usa un *personal access token (classic)* con
`read:packages`, emitido por un usuario con acceso de lectura al repositorio. GitHub Packages
para Maven requiere un token clásico y rechaza los tokens *fine-grained*.

En tu equipo, guarda las credenciales en `~/.gradle/gradle.properties`.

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

En el repositorio de tu app, guarda el nombre de usuario de GitHub en la variable `KORE_PACKAGES_USER`
y su token clásico con el permiso `read:packages` en el secreto `KORE_PACKAGES_TOKEN`.
Pasa ambos valores al paso que ejecuta Gradle en GitHub Actions.

```yaml
- run: ./gradlew spotlessCheck build
  env:
    KORE_PACKAGES_USER: ${{ vars.KORE_PACKAGES_USER }}
    KORE_PACKAGES_TOKEN: ${{ secrets.KORE_PACKAGES_TOKEN }}
```

Cuando `GITHUB_ACTIONS` vale `true`, Gradle lee ambas variables del entorno. En tu equipo,
lee las credenciales de `~/.gradle/gradle.properties`. Para acceder a los paquetes privados de Kore
desde el repositorio de tu app, necesitas el token clásico.

Para probar cambios locales de Kore, ejecuta `./gradlew publishToMavenLocal`, agrega
`mavenLocal()` a ambos bloques de repositorios y usa la versión de desarrollo `0.0.0-local`.

Aplica el complemento de Kore en cada módulo que declare registros. Este ejemplo configura una app
para JVM. Para un módulo multiplataforma, aplica `org.jetbrains.kotlin.multiplatform` y configura
las plataformas de destino.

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

Con Kotlin 2.5.x, el complemento exige [argumentos nombrados](doc/style.es.md#e3--los-argumentos-siempre-van-nombrados)
por defecto. Puedes desactivar E3 en cada módulo con `kore { namedArguments = false }`.
Para agregar los nombres de los argumentos de forma automática, ejecuta `./gradlew koreNameArguments`
y luego `./gradlew spotlessApply`. Revisa los cambios y vuelve a activar E3 donde lo hayas desactivado.
Consulta la [referencia del complemento](site/src/content/docs/es/reference/plugin.mdx).

Kore usa la versión de KSP que declares. En los módulos donde configura el registro de dependencias,
el complemento agrega `kore-compiler` y `kore-sync` con su misma versión. En las capas de dominio y navegación agrega
`kore-annotations` y `koin-core`. En las demás, agrega `kore`. Todas las capas salvo la de navegación
también incluyen `kore-output`.

El complemento admite Kotlin JVM, Kotlin Multiplatform y apps Android con Kotlin integrado en AGP 9.
Kore reconoce la capa de aplicación por rutas como `:apps:main`. Si el módulo no tiene una capa asignada,
también infiere `app()` cuando aplicas `application` o `com.android.application`. Para determinar el paquete,
busca primero `packageName`, luego el `namespace` de Android y finalmente el `group` de Gradle.

En apps multiplataforma y Android, el complemento genera `KoreStart.kt` al sincronizar el proyecto.
En JVM, el IDE debe ejecutar `prepareKotlinIdeaImport` al importar el proyecto. También puedes ejecutar
`generateKoreStart` directamente. El IDE puede reconocer `startKore()` aunque marque un error en
`koreModules` dentro de `KoreStart.kt`. KSP genera `koreModules` al compilar.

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
excluir módulos. Consulta [Sistema de diseño](doc/guide.es.md#el-design-system) para integrar y validar el tema.

### Resultados tipados

En la capa de dominio, usa `Output<T, E>` en el contrato del repositorio para indicar qué datos devuelve
cada llamada y qué errores maneja la app. Cuando obtienes la interfaz de un repositorio con `@Repository`
por medio de Koin, Kore pone en cola las llamadas a las funciones `suspend` por defecto. Las funciones
que devuelven `Flow` o un subtipo y las llamadas directas a la implementación evitan la cola.
Usa `@Concurrent`, `@QueueKey` y `@SharedQueue` para configurar las
[colas de los repositorios](doc/processor.es.md#las-colas-de-los-repositorios).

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

Si tu app inicia Koin directamente, importa `AgentChatKore` y `koinModule` de
`com.keltam.kore.agent.ui` y agrega `modules(modules = AgentChatKore().koinModule)` al bloque
`startKoin`. Si también cargas `koreModules` para conservar los registros que genera Kore,
usa `kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` para cargar el chat una sola vez.

Llama a `rememberAgentChatOwner()` junto a `KoreNavHost`, fuera de los destinos, y pasa el resultado
a `agentChatViewModel(owner = owner)`. Ambas funciones están en `com.keltam.kore.agent.ui`.

Puedes cambiar de destino o recrear la composición sin perder la sesión mientras el componente padre
conserve su `ViewModelStore`, como ocurre al girar la pantalla en Android. Cuando el sistema limpia
ese almacén, libera el ViewModel y cancela el turno activo. Si no hay un `LocalViewModelStoreOwner`
padre, la sesión dura lo mismo que la composición. Si el sistema recrea el proceso, el chat recupera
el estado guardado que haya disponible e inicia otra sesión.

### Voz en el chat

Si el motor de voz está disponible, puedes dictar texto o usar el modo de voz. Para desactivar ambos,
usa `AgentChatConfig(voiceEnabled = false)`. Configura el idioma con `voiceLanguageTag` (una etiqueta
BCP 47, `en` por defecto). Para elegir otro motor, como Whisper, registra
`single<SpeechRecognizer> { recognizer }` en Koin. Si no registras ninguno, el chat usa
`KoreSpeech.recognizer()`, que incluye el motor web en los navegadores compatibles.

El dictado agrega el texto al final del borrador y respeta lo que escribas con el teclado.
En el modo de voz, el chat envía cada frase cuando terminas de hablar y conserva el borrador.
El micrófono queda en pausa durante todo el turno, incluso mientras confirmas el uso de herramientas.
La captura se detiene cuando cancelas el turno, borras la conversación, minimizas el chat o lo cierras.
Si usas tu propia interfaz, llama a `AgentChatViewModel.onChatHidden()` desde el hilo de la interfaz
al ocultarla o retirarla de la composición.

- **Android.** Declara `android.permission.RECORD_AUDIO` en el manifiesto de la app o
  comprueba que el manifiesto combinado incluya el permiso que declara el backend. Con Whisper, crea
  `AndroidMicrophonePermission(activity = activity)` en `onCreate` y llama a `request()` desde una
  acción del usuario antes de enviar `StartDictation` o `EnableVoiceMode`.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en `Info.plist` y usa
  `IosMicrophonePermission.request()` antes de escuchar con Whisper. Incluye
  `NSSpeechRecognitionUsageDescription` y pide autorización de reconocimiento si el motor
  usa el framework Speech de Apple. Whisper usa el micrófono mediante AVFoundation.
- **Web.** El navegador solicita permiso al iniciar el reconocimiento y puede usar un
  servicio remoto. Si falla el motor o el usuario deniega el permiso, puede seguir escribiendo.

Para pedir permiso desde el chat, personaliza el parámetro `input` de `AgentChatScaffold` e intercepta
`StartDictation` y `EnableVoiceMode`. También puedes pedirlo desde un control de la app antes de abrir
el chat. Si tu propio motor gestiona el permiso, debe pedirlo al iniciar `SpeechRecognizer.listen`
y emitir `SpeechError.PermissionDenied` si el usuario lo deniega.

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

Ten en cuenta estas reglas al ejecutar la app.

- **Escritorio.** En Desktop (JVM), `kore` incluye `kotlinx-coroutines-swing` en tiempo de ejecución.
  Así, `Dispatchers.Main` usa el hilo de eventos de Swing que usa Compose Desktop. No tienes que agregar
  otra dependencia. Si tu app JVM necesita otro `Dispatchers.Main`, excluye `kotlinx-coroutines-swing`.
- **Hilos.** El ViewModel usa el dispatcher `main` de su `DispatcherProvider`, que corresponde al
  hilo principal de la app. Puedes enviar intents y leer el estado desde cualquier hilo. Modifica el estado
  y los subestados en `main`. Consulta las reglas completas en el KDoc de `KoreViewModel`.
- **`setUiState { }`.** Kore puede ejecutar el reductor varias veces. Usa una función pura, sin llamadas
  que puedan suspenderse. Espera el resultado fuera del bloque, como en
  `val items = repository.load(); setUiState { copy(items = items) }`.
- **Errores sin capturar.** Si una `@Action` deja escapar un error, Kore lo captura y, por defecto, imprime
  la traza. Usa `UncaughtIntentErrors.install { }` para enviar los errores a un servicio de informes
  de fallos o a tu propio registro. Kore omite la cancelación del intent, pero informa de otras
  excepciones de tipo `CancellationException`, por ejemplo cuando vence un `withTimeout` dentro de la acción.
  Para mostrar los errores, llama a `UncaughtIntentErrors.collect { }` una sola vez en la raíz de la interfaz.
  Kore conserva solo el último error pendiente y lo entrega a un único colector.
- **Efectos.** El manejador procesa los efectos uno por uno, en el orden de envío. Si se suspende, por ejemplo
  al navegar, retrasa el siguiente efecto sin cancelarlo. Usa un `UiSubstate` para mostrar contenido que
  cambia al llegar otro valor, como un diálogo o un snackbar. Kore guarda hasta 64 efectos pendientes.
  Si el búfer está lleno, descarta el efecto entrante y avisa a `UncaughtIntentErrors`.

Con Kotlin 2.5.x, Kore activa Mokkery por defecto. Con otras versiones, lo omite y te avisa una vez
por compilación. Para las pruebas unitarias de apps con Kotlin integrado en AGP 9, declara
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` en el bloque `plugins` de la raíz.

En los proyectos que genera la CLI, `new repository` coloca en `fixture` los constructores de modelos
que comparten las pruebas de `data` y `ui`. El comando `new usecase` genera los de `Params` y `Result`
junto a la prueba del caso de uso, en `commonTest` del módulo `domain`. Las pruebas usan ViewModels
y casos de uso reales y simulan las interfaces externas.

Para probar ViewModels, usa `com.keltam.kore:kore-test`. Crea el modelo dentro de
`runKoreTest { }` para que use el dispatcher de prueba que instala en `KoreDispatchers.provider`.
Kore deja intacto `Dispatchers.Main`. Si el código que pruebas o alguna de sus dependencias usa
`Dispatchers.Main`, puede que necesites configurarlo con `Dispatchers.setMain`.

Si creas el ViewModel a mano, llama a `bindKoreIntents` con la función que genera KSP para cada
clase con `@KoreModel` (`dispatch<ViewModel>Intent`). Sin esa conexión, los intents quedan en espera
indefinidamente. A los cinco segundos del primer intent, Kore envía un único aviso a `UncaughtIntentErrors`.
El mensaje de `awaitIdle` también sugiere revisar esa conexión si se agota el tiempo de espera.

En los proyectos que genera la CLI, `./gradlew desktopTest testAndroidHostTest` ejecuta las pruebas
comunes, prueba las pantallas reales con Compose y Mokkery y comprueba el arranque de Android con Robolectric.
El comando `new repository` genera `*RepositoryIntegrationTest` para probar el repositorio con el almacén
real en memoria. El comando `new api` genera `*RemoteDSIntegrationTest` para probar la fuente de datos
remota y el mapeador con `fakeHttpClient`, aunque la feature también tenga un repositorio.

Consulta la guía de [pruebas unitarias, de interfaz y de integración](doc/testing.es.md).

### La capa de Compose

Para cada función con `@KoreScreen`, KSP busca en el mismo paquete la clase `<X>ViewModel` con
`@KoreModel`. Llama a la función `<X>Screen`, también para diálogos y hojas inferiores. Usa
`Stateful<XViewModel> { … }` en el cuerpo. Cada parámetro debe tener un valor predeterminado.
La función no admite el ViewModel como parámetro.

`Stateful` reutiliza el ViewModel de la entrada de la pila de navegación si coinciden el
`ViewModelStoreOwner` y la clase exacta que pediste. En los demás casos, lo busca en Koin,
salvo en las vistas previas.

Dentro del bloque puedes usar `uiState()`, `execUiIntent(intent = intent)`, `OnUiEffect { }` e `isLoading()`.
Para trabajar con subestados tienes `uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`, `UiSubstateIsEnabled<T> { }`,
`enableUiSubstate`, `disableUiSubstate<T>()` y `disableAllUiSubstates()`. El bloque `OnInit { }` se ejecuta
una vez por ViewModel. Si la pantalla sale de la composición antes de que termine el bloque,
Kore vuelve a intentarlo en la siguiente visita.

Este ejemplo usa la instancia de `KoreNavigation` que Kore registra en Koin cuando la app incluye
`kore-navigation` y `kore-driver`. El manejador del efecto llama a `back()` en el host predeterminado.

```kotlin
import com.example.session.SessionUiEffect as UiEffect
import com.example.session.SessionUiIntent as UiIntent
import com.example.session.SessionUiSubstate as UiSubstate
import com.keltam.kore.navigation.KoreNavigation
import org.koin.mp.KoinPlatform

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
            val navigator = KoinPlatform.getKoin().get<KoreNavigation>()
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

- **Subestados.** `DialogUiSubstate`, `BottomSheetUiSubstate` y `FlexModalUiSubstate` muestran su contenido
  mientras el subestado está activo. El modal flexible muestra un diálogo en ventanas anchas y una hoja
  inferior en ventanas estrechas. Llama a `dismiss()` para cerrarlo. El componente base `ModalUiSubstate`
  muestra el contenido donde lo declaras. Coloca `SnackbarHostUiSubstate` en el parámetro `snackbarHost`
  de un `Scaffold` para poner los snackbars en cola y mostrarlos uno por uno. Tu app define el tema,
  los componentes visuales y el contenido de cada uno, incluido el snackbar.
- **Subestados globales.** Usa `GlobalUiSubstate(substates = { … }) { … }` en la raíz de la interfaz
  para definir una sola vez cómo mostrar un error, una sesión vencida u otro subestado común a varias
  pantallas. Cada `Stateful` los muestra con su propio ViewModel, que los activa igual que cualquier
  otro subestado, por ejemplo con `ErrorDialog(message = message).enable()`.
- **Vistas previas.** `ScreenPreview(uiState = uiState) { SessionScreen() }` muestra la pantalla sin
  ViewModel ni Koin. La vista previa aporta el estado y los subestados y define qué hacer con cada
  tipo de intent. Omite el tema y `OnInit`, y no envía efectos a `OnUiEffect`.
- **`OnInit` al recrear el proceso.** Kore guarda en memoria tanto el estado como la marca de inicialización.
  Si el sistema recrea el proceso, el ViewModel vuelve a inicializarse.

### Fuentes de datos remotas

Activa `kore { networking() }` en los módulos que declaran interfaces `@RemoteDS` o funciones
`@HttpClientInstance`. Con configuración manual, agrega `kore-networking` de la misma versión que
`kore-compiler`. Configura un motor de Ktor por plataforma. Para usar JSON en el ejemplo, aplica el complemento
de serialización de Kotlin en el módulo del DTO y agrega `ktor-client-content-negotiation` y
`ktor-serialization-kotlinx-json` al módulo del cliente.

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
`@RemoteDS(client = "status")`. Al compilar, KSP comprueba los registros de clientes en todos los módulos que carga la app.

El comando `kore new api profile Profile` genera la interfaz `@RemoteDS`, el modelo, el DTO y el mapeador.
`<X>RemoteDSIntegrationTest` prueba el GET, el mapeo y un error HTTP con `fakeHttpClient`.
Consulta la [guía de clientes HTTP](doc/guide.es.md#6-clientes-http).

Si tu módulo incluye Ktor y ejecutas pruebas de `js` y `wasmJs` en el navegador, ajusta la configuración
de Karma. La biblioteca kotlinx-io, una dependencia de Ktor, deja una expresión `import.meta` en el
paquete de pruebas que el navegador rechaza. Aplica el
[ajuste de la guía de pruebas](https://docs.keltam.com/kore/es/guides/testing/#karma-y-ktor-en-web).

### Voz en Web

El navegador puede usar un servicio remoto para reconocer la voz. Si el reconocimiento no está
disponible, puedes seguir escribiendo en el chat.

### Dictado local con Whisper

Agrega `com.keltam.kore:kore-speech-whisper` a los conjuntos de fuentes de Android, iOS o Desktop.
Crea un reconocedor en el punto de entrada de cada plataforma e inyéctalo en el código compartido
como `SpeechRecognizer`. En iOS y Desktop usa `KoreSpeechWhisper.recognizer(config = config)`.
En Android, pasa `context` y `config` a `KoreSpeechWhisper.recognizer`.

Usa una sola instancia por app. Al activar la voz, puedes llamar a `prepare { progress -> … }`
en el reconocedor de Whisper. También puedes dejar que `listen(languageTag = "en-US")` inicie
la preparación y emita `SpeechEvent.Preparing`. El motor usa el idioma base de la etiqueta BCP 47.
Si cancelas la recolección del flujo, el motor libera el micrófono y la descarga continúa. Para detenerla, llama a `cancelPreparation()`. En la siguiente preparación,
Whisper reutiliza el archivo si el tamaño y el SHA-256 coinciden con los del modelo.

Con `WhisperConfig` puedes elegir un directorio privado de caché e indicar la URL, el tamaño y el SHA-256
de un `WhisperModel` multilingüe. Por defecto, Whisper descarga Small Q5_1 en Android e iOS y Large V3
Turbo Q5_0 en Desktop. En móviles, guarda el modelo en el directorio de la app. En Desktop, usa la caché
del usuario. Whisper procesa el audio en el dispositivo.

- **Android.** El manifiesto del backend declara `RECORD_AUDIO`. Crea
  `AndroidMicrophonePermission(activity = activity)` durante `onCreate` y llama a `request()` desde una
  acción del usuario antes de escuchar.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en el `Info.plist` de la app y pide acceso
  con `IosMicrophonePermission.request()`.
- **Desktop.** Whisper está disponible en macOS con Apple Silicon, Windows x64 y Linux x64.
  Para una app empaquetada en macOS, incluye `NSMicrophoneUsageDescription` y, si usa App Sandbox,
  habilita el entitlement de entrada de audio `com.apple.security.device.audio-input`.
  Si el sistema entrega silencio digital, la sesión informa `SpeechError.NoAudio`.

## Desarrollo

Consulta la [guía de estilo de Kotlin](doc/style.es.md#configuración). Antes de enviar cambios, aplica
el formato con `./gradlew spotlessApply` y compruébalo con `./gradlew spotlessCheck`. Si cambias las reglas,
ejecuta también `./gradlew :kore-gradle-plugin:kore-ktlint-rules:test`. El compilador comprueba los argumentos
nombrados tanto en el código de producción como en las pruebas. Para probar la regla o agregar nombres
a los argumentos, sigue el [procedimiento de E3](doc/style.es.md#migrar-argumentos-con-e3).

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el job rápido del CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal() (versión 0.0.0-local)
```

`kore.ios` solo acepta `true` (el valor predeterminado) y `false`. Para evitar que un error de escritura
desactive iOS sin que lo notes, Gradle detiene la configuración si recibe otro valor, como `ture` o `1`.

Instala estas herramientas en tu equipo.

- **JDK 21 o posterior** para ejecutar `gradlew`. Puedes usar Temurin o el JBR de Android Studio.
  Android Lint necesita Java 21 porque `kore-speech-whisper` usa esa versión. Gradle descarga los JDK
  17 y 21 si faltan. La constante `KORE_JVM_TOOLCHAIN` de `build-logic` fija la versión predeterminada
  en 17. Tanto `ci.yml` como `release.yml` instalan los JDK 17 y 21.
- **Android SDK** con la plataforma de compilación `platforms;android-37.1`. Indica la ruta en
  `ANDROID_HOME` o en `sdk.dir` dentro de `local.properties`. Mantén ese archivo fuera del control de versiones.
- **Chrome o Chromium** para las pruebas de `js` y `wasmJs` en el navegador. Si el navegador está en otra
  ruta, indícala con `CHROME_BIN`.
- **Xcode** en macOS para compilar para iOS.

Las pruebas de `commonTest` se ejecutan en Desktop (JVM), Android, `js`, `wasmJs` y, en macOS, también en iOS.
En Android, `testAndroidHostTest` prueba la variante Android de Kore en la JVM sin Robolectric.
Estas pruebas no usan el `Looper` ni el `Dispatchers.Main` de Android. Las pruebas de `kore-compose` que
muestran la interfaz con `runComposeUiTest` están en `desktopTest` y solo se ejecutan en Desktop.

Si actualizas Kotlin, Compose u otra dependencia que use npm, los archivos `yarn.lock` de `kotlin-js-store/`
pueden quedar desactualizados. En ese caso, las compilaciones de `js` y `wasmJs` fallan hasta que regeneres
los archivos. Ejecuta `./gradlew kotlinUpgradeYarnLock kotlinWasmUpgradeYarnLock` e incluye los cambios
de `kotlin-js-store/` en el control de versiones.

El [flujo de CI](.github/workflows/ci.yml) usa una Mac del proyecto para ejecutar `build` sin iOS
en cada PR, en cada push a `main` y cuando inicias el flujo a mano. También ejecuta `publishToMavenLocal` y comprueba los POM,
los archivos `.module` y el marcador del complemento. Cada módulo publicado necesita su propia descripción
en `build.gradle.kts`. El trabajo `build-macos` solo se ejecuta cuando inicias el flujo a mano e incluye iOS.
El flujo de publicación también prueba iOS. El [flujo del sitio](.github/workflows/pages.yml) publica la guía
desde `main` en el directorio `kore/` del repositorio público `keltam-labs/docs`.

Si falla una tarea de compilación de Gradle, puedes descargar los informes de pruebas durante siete días
desde la pestaña *Summary* de la ejecución. Busca el artefacto `test-reports-<job>` tanto en CI como
en el flujo de publicación.

[Dependabot](.github/dependabot.yml) busca actualizaciones cada mes. Agrupa las acciones de GitHub en un PR
y Kotlin, KSP, kctfork, Compose Multiplatform, AGP, el wrapper de Gradle y foojay en otro. Ktor tiene
su propio grupo. Si al actualizar Kotlin cambian las dependencias de npm, regenera los archivos `yarn.lock`
en la rama del PR como se indica arriba para que pasen las pruebas de CI.
Mantén `gradle/actions/setup-gradle` en la versión 5 y revisa manualmente los cambios de versión mayor.

### Publicar una versión

Al subir un tag `vX.Y.Z` que apunta a un commit de `main`, el
[flujo de publicación](.github/workflows/release.yml) publica los artefactos con la versión `X.Y.Z`.
El paso de publicación de Gradle se ejecuta en macOS para incluir iOS.

Antes de crear el tag, abre un PR a `main`. Agrega la sección `## [X.Y.Z] - AAAA-MM-DD` a ambas
versiones del [registro de cambios](CHANGELOG.es.md). Mueve a esa sección el contenido de «Sin publicar»
(«Unreleased» en inglés), deja vacío el apartado «Sin publicar» y actualiza los enlaces del final.
En el mismo PR, cambia `var version` en `cli/cli.go` a `X.Y.Z`.
Cuando el PR esté en `main`, actualiza tu rama local y crea el tag anotado.

```bash
git switch main && git pull --ff-only && git tag -a vX.Y.Z -m "Kore X.Y.Z" && git push origin vX.Y.Z
```

El flujo se detiene antes de compilar si el tag no sigue el formato exacto `vX.Y.Z` (sin sufijos como
`-rc1`), si el commit no pertenece a `main` o si la versión de la CLI difiere de `X.Y.Z`. En esos casos,
el flujo no publica nada. Borra el tag con `git push origin :refs/tags/vX.Y.Z && git tag -d vX.Y.Z`.

Una vez que Gradle publica los artefactos, `cli-release` crea la versión en GitHub Releases si hace falta,
adjunta los binarios y sube el tag `cli/vX.Y.Z` para `go install`. Al crear la versión, usa el título
`Kore X.Y.Z` y toma las notas de la sección correspondiente de `CHANGELOG.md` en inglés. Si falta esa sección,
`cli-release` falla al intentar crear la versión.

GitHub deja que termine la publicación en curso y mantiene como máximo una en espera. Si subes dos tags
durante una publicación, GitHub cancela la primera ejecución pendiente y tienes que reiniciarla.

Al ejecutar `./gradlew publish`, las tareas `PublishToMavenRepository` bloquean la publicación si faltan
credenciales, si `kore.version` no sigue el formato `X.Y.Z` o si `kore.ios=false`. Gradle toma ambas credenciales
de una sola fuente. En GitHub Actions usa `GITHUB_ACTOR` y `GITHUB_TOKEN`. En tu equipo usa `keltam.gpr.user`
y `keltam.gpr.token` de `~/.gradle/gradle.properties`. Las tareas `build` y `publishToMavenLocal` omiten
esos pasos de publicación y no requieren credenciales.

El flujo compila y prueba todo antes de subir el primer artefacto. La publicación no es atómica.
Si la conexión se interrumpe a mitad del proceso, solo algunos artefactos tendrán la versión `X.Y.Z`.
GitHub Packages rechaza las versiones duplicadas, así que *Re-run failed jobs* falla al llegar al primer
artefacto que se publicó. Tienes dos opciones para recuperarte.

- En GitHub Packages, elimina la versión `X.Y.Z` de cada paquete que se publicó. En la página del paquete,
  abre *Package settings* › *Manage versions*. Luego vuelve a ejecutar el flujo.
- Omite esa versión. En otro commit de `main`, cambia `var version` en `cli/cli.go` a la siguiente versión
  de parche y agrega la sección correspondiente a `CHANGELOG.md` y `CHANGELOG.es.md`.
  Crea el tag anotado `vX.Y.(Z+1)` en ese commit y súbelo.

## Licencia comercial

Kore es software propietario. Su uso requiere una suscripción comercial que incluye actualizaciones y soporte.
Consulta la [licencia](LICENSE). Contacto hello@keltam.com.
