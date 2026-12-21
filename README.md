<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="doc/assets/isotipo-oscuro.svg">
    <img src="doc/assets/isotipo.svg" alt="Kore" width="128">
  </picture>
</p>

# Kore

[Español](README.es.md)

**Interactive guide with a step-by-step tutorial** · <https://docs.keltam.com/kore/>

Kore is an MVI framework for Kotlin Multiplatform and Compose Multiplatform on Android, iOS,
Desktop and Web. In your view model, mark the function that handles each intent with `@Action`.
Kore’s KSP processor checks that every intent has exactly one handler and generates the dispatch code.

Kore also generates Koin registrations for view models, use cases, repositories, data sources
and layerless definitions. It connects typed routes to screens so you can navigate from view model
actions. See the [navigation guide](https://docs.keltam.com/kore/guides/navigation/) and the
[roadmap](doc/roadmap.md).

## Status

This documentation covers **Kore 0.3.0**. See the [changelog](CHANGELOG.md).

### Documentation

The English documents are canonical. In the repository root and `doc/`, look for the `.es.md`
suffix for Spanish. On the site, Spanish pages live under `es/`. The [glossary](doc/glossary.md)
lists terms in both languages.

- [Use Kore](doc/guide.md) to build a screen, from defining the MVI contract to registering the view model in Koin.
- [The processor](doc/processor.md) covers generated code and every `[Kore]` compile-time error.
- [Deep links](site/src/content/docs/guides/deep-links.md) open screens from URLs on Android, iOS, Desktop and Web.
- [Development MCP](site/src/content/docs/guides/mcp.md) lets you inspect the project and control a debuggable app.
- [Use the driver](site/src/content/docs/guides/driver.md) to inspect and control the app in process.
- [Integrate the agent](site/src/content/docs/guides/agent.md) to control the app with an embedded assistant.
- [Set up agent chat](site/src/content/docs/guides/kore-agent-ui.md) with a bubble, a panel or a custom UI.
- [Add speech](site/src/content/docs/guides/kore-speech.md) with the browser or Whisper.
- [Unit, UI and integration tests](doc/testing.md) use `kore-test`.
- [The desktop sample](samples/desktop/README.md) shows how the layers work together. CI builds and tests it.
- [The roadmap](doc/roadmap.md) covers structure checks and the CLI.

| Artifact | Status | Contents |
|---|---|---|
| `com.keltam.kore:kore-annotations` | Tested | `@Action`, `UiIntent` and annotations for layers, Koin registration, navigation, Kore spec fields and the design system (`@KoreTheme` and `@OutsideTheme`) |
| `com.keltam.kore:kore-spec` | Tested | Typed model and JSON codec for the Kore spec |
| `com.keltam.kore:kore` | Tested | `@KoreModel`, `@Kore`, `@KoreModule`, `@KoreManifest`, the `kore-annotations` API and the MVI runtime (`KoreViewModel`, `UiState`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState`) |
| `com.keltam.kore:kore-output` | Tested | `Output<T, E>` for typed success values and app errors |
| `com.keltam.kore:kore-sync` | Tested | Per-key queues for generated code and their Koin registration |
| `com.keltam.kore:kore-test` | Tested | `runKoreTest { }`, `awaitIdle`, `awaitCondition` and `collectUiEffects` for testing a `KoreViewModel` in `commonTest`. Includes `fakeHttpClient` for offline HTTP tests and exposes `kotlinx-coroutines-test` as `api`. Keep it in `commonTest` and out of `commonMain` |
| `com.keltam.kore:kore-compiler` | Tested | The KSP processor generates intent dispatch to each `@Action` and Koin registrations for ViewModels, layers and layerless definitions. It checks their rules at compile time |
| `com.keltam.kore:kore-compose` | Tested | The Compose layer includes `Stateful<VM> { }` and its interactors, `OnInit { }`, substate components (dialog, bottom sheet, flexible modal, snackbars), global substates and `ScreenPreview` |
| `com.keltam.kore:kore-navigation` | Tested | `@KoreScreen` destinations, graphs and hosts built on Navigation Compose |
| `com.keltam.kore:kore-driver` | Tested | Optional in-process driver that inspects active screens, dispatches intents and controls navigation |
| `com.keltam.kore:kore-mcp` | Tested | Optional development bridge between the debuggable app and `kore mcp` over a local WebSocket |
| `com.keltam.kore:kore-agent` | Tested | Optional embedded agent with per-tool permissions and a Claude client |
| `com.keltam.kore:kore-agent-ui` | Tested | Optional chat ViewModel and components for a bubble, panel or embedded UI, with per-tool confirmation, dictation and voice mode |
| `com.keltam.kore:kore-speech` | Tested | Cross-platform dictation and voice turns. Web includes recognition through `KoreSpeech.recognizer()`. Use `kore-speech-whisper` on Android, iOS and Desktop |
| `com.keltam.kore:kore-speech-whisper` | Tested | Optional local recognition backend for Android, iOS and Desktop |
| `com.keltam.kore:kore-networking` | Tested | Optional typed network results, HTTP calls and Koin registration for Ktor clients |
| `com.keltam.kore:kore-gradle-plugin` | Tested | The `com.keltam.kore` plugin configures the runtime, KSP, formatting and E3. It adds Mokkery to Kotlin Multiplatform, JVM and Android tests |
| `com.keltam.kore:kore-ktlint-rules` | Tested | Kore formatting rules for ktlint |
| `com.keltam.kore:kore-named-arguments` | Tested | FIR plugin that checks named arguments (E3) and generates the report `koreNameArguments` uses to insert missing names |

## CLI

Your subscription gives you read access to the private `keltam-labs/kore` repository. You also need
that access to download binaries from GitHub Releases. To install the CLI with Go 1.26 or later,
mark the module as private. If `GOPRIVATE` already contains patterns, append `github.com/keltam-labs/kore`
after a comma. Use this command only if the list is empty.

```sh
go env -w GOPRIVATE=github.com/keltam-labs/kore
```

If you use other private modules from the same organization, you can use `github.com/keltam-labs/*`.
To authenticate with GitHub, configure Git to rewrite GitHub HTTPS URLs to SSH or add a token
with read access to `~/.netrc`.

Before building, set up GitHub Packages credentials as described under [Usage](#usage).
The example includes the web targets, so you’ll need Chrome or Chromium for browser tests.
Outside macOS, add `-Pkore.ios=false` to the Gradle command.

```sh
go install github.com/keltam-labs/kore/cli/cmd/kore@v0.3.0
kore init Notes --package com.example.notes --web
cd Notes
./gradlew spotlessCheck build
```

Use `@Description` on a route class to describe the screen, on an intent class to explain what
the intent does and on its properties to document the arguments. Run `kore docs` to generate
documentation and diagrams from the Kore spec. In CI, run `kore docs --check` to detect stale files.
With `kore mcp`, an MCP client can query the spec and project index. Enable the bridge in a debuggable
app to let the client inspect and control it.

See the [CLI reference](https://docs.keltam.com/kore/reference/cli/).

## Requirements

- **Gradle 9.6.0 or later** to apply the `com.keltam.kore` plugin.
- **Kotlin** 2.5 or later for the libraries. The E3 checker and `koreNameArguments` require Kotlin 2.5.x.
  If the Kotlin version differs, including when AGP supplies it, Kore skips E3 and warns once per build.
  Running `koreNameArguments` with an unsupported version fails.
- **Targets** include Android (`minSdk` 24), iOS (`iosArm64` and `iosSimulatorArm64`, without
  simulator support on Intel Macs), Desktop (JVM) and Web (browser-only `js` and `wasmJs`).
- **JDK 17** or later on JVM and Android for the base artifacts. The optional `kore-speech-whisper`
  backend requires Android API 26 and JVM 21.
- **API dependencies** set the minimum versions for consumers. Kore exposes `kotlinx-coroutines-core`
  1.11.0, JetBrains’ KMP `lifecycle-viewmodel` and `lifecycle-viewmodel-savedstate` 2.11.0 and Koin 4.2.2
  (`koin-core` and `koin-core-viewmodel`) as `api`. `kore-compose` adds Compose Multiplatform 1.13.0
  (`runtime` and `ui`) and `koin-compose-viewmodel` 4.2.2. `kore-networking` adds `ktor-client-core` 3.6.2
  and `kotlinx-serialization-json` 1.11.0.

| Test tool | Version | Compilations |
|---|---|---|
| Mokkery (`dev.mokkery`) | 3.7.0 with Kotlin 2.5.x | KMP (including `androidHostTest`), JVM and Android app tests. |
| Compose UI Test | 1.13.0 | Screens and the app root in `desktopTest` and desktop JVM tests. |
| Robolectric | 4.17 | Android app startup in `androidHostTest` on the JVM. |

## Usage

The commercial subscription includes read access to the private `keltam-labs/kore` repository.
To download the plugin and Maven artifacts, use a *personal access token (classic)* with
`read:packages` from a user who has read access to the repository. GitHub Packages for Maven
requires a classic token and rejects fine-grained tokens.

Locally, store your credentials in `~/.gradle/gradle.properties`.

```properties
keltam.gpr.user=<your GitHub username>
keltam.gpr.token=<token with read:packages>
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
            content { includeGroup("com.keltam.kore") } // plugin marker and plugin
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

### Configure CI

In your app repository, set the `KORE_PACKAGES_USER` variable to the GitHub username and the
`KORE_PACKAGES_TOKEN` secret to that user’s classic token with `read:packages`. Pass both to
the Gradle step of the client workflow.

```yaml
- run: ./gradlew spotlessCheck build
  env:
    KORE_PACKAGES_USER: ${{ vars.KORE_PACKAGES_USER }}
    KORE_PACKAGES_TOKEN: ${{ secrets.KORE_PACKAGES_TOKEN }}
```

Gradle uses both variables when `GITHUB_ACTIONS` is `true`. Outside Actions, it reads both credentials
from `~/.gradle/gradle.properties`. Reading private Kore packages from your app repository requires
the classic token.

To test local Kore changes, run `./gradlew publishToMavenLocal`, add `mavenLocal()` to both
repository blocks and use the development version `0.0.0-local`.

Apply Kore in each module that declares registrations. This example configures a JVM app.
For a multiplatform module, apply `org.jetbrains.kotlin.multiplatform` and configure its targets.

```kotlin
// app build.gradle.kts
plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("com.google.devtools.ksp") apply false
    id("com.keltam.kore")
}

kore {
    app()
    packageName.set("com.example.notes")
    // compose()   // add kore-compose
    // networking() // enable Ktor, @RemoteDS interfaces and @DtoMapper
    // mocks = false // disable Mokkery in this module
    // testing()   // add kore-test to test dependencies
}
```

With Kotlin 2.5.x, the plugin requires [named arguments](doc/style.md#e3--always-use-named-arguments)
by default. You can disable E3 per module with `kore { namedArguments = false }`.
To add argument names automatically, run `./gradlew koreNameArguments` followed by
`./gradlew spotlessApply`. Review the changes and re-enable E3 in any modules where you disabled it.
See the [plugin reference](site/src/content/docs/reference/plugin.mdx).

Kore uses the KSP version you declare. In modules where the plugin configures dependency registration,
it adds `kore-compiler` and `kore-sync` at the plugin version. Domain and navigation modules get
`kore-annotations` and `koin-core`. Other layers get `kore`. Every layer except navigation also
gets `kore-output`.

The plugin supports Kotlin JVM, Kotlin Multiplatform and Android apps with AGP 9’s built-in Kotlin.
Kore recognizes the app layer from paths such as `:apps:main`. In a module with no assigned layer,
it also infers `app()` from `application` or `com.android.application`. It looks for the app package
in `packageName`, the Android `namespace` and the Gradle `group`, in that order.

The plugin generates `KoreStart.kt` during IDE sync for Multiplatform and Android apps. For JVM apps,
the IDE must run `prepareKotlinIdeaImport` on import, or you can run `generateKoreStart` directly.
The IDE can resolve `startKore()` even if it flags `koreModules` inside `KoreStart.kt`.
KSP generates `koreModules` when you compile.

```kotlin
import com.example.notes.startKore

fun main() {
    startKore()
}
```

On Android, call `startKore()` in `Application.onCreate`. To supply the Android context, add
`io.insert-koin:koin-android` and use `androidContext`.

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

The [multi-module guide](doc/guide.md#multi-module-projects) covers indirect dependencies and
module exclusions. See [Design system](doc/guide.md#design-system) to integrate and validate the theme.

### Typed results

Use `Output<T, E>` in a domain repository contract to specify both the data a call returns and the
errors your app handles. When Koin resolves the interface for an `@Repository` implementation,
Kore queues calls to its `suspend` functions by default. Functions that return `Flow` or a subtype
bypass the queue. Direct calls to the implementation also bypass it. Configure the queues with
`@Concurrent`, `@QueueKey` and `@SharedQueue`. See [repository queues](doc/processor.md#repository-queues).

```kotlin
import com.keltam.kore.output.Output

sealed interface NotesError {
    data object NotesUnavailable : NotesError
}

interface NotesRepository {
    suspend fun notes(): Output<List<Note>, NotesError>
}
```

### Agent chat ViewModel

Add `com.keltam.kore:kore-agent-ui` to the app and register your `LlmClient` in Koin.
With `kore { app() }`, Kore discovers the chat module at compile time and `startKore { … }` loads
it alongside the app modules. You can also register an `AgentChatConfig`.

If the app manages its own Koin startup, import `AgentChatKore` and `koinModule` from
`com.keltam.kore.agent.ui`. Load
`modules(modules = AgentChatKore().koinModule)` in its `startKoin` block. If that block also loads
`koreModules` to keep the app’s generated registrations, add
`kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` to load chat only once.

Call `rememberAgentChatOwner()` alongside `KoreNavHost`, outside the individual destinations.
Pass the result to `agentChatViewModel(owner = owner)`. Both functions are in `com.keltam.kore.agent.ui`.

The session stays in memory across navigation and composition recreation as long as the parent
retains its `ViewModelStore`, as it does on Android during rotation. Clearing the store releases
the view model and cancels the active turn. Without a parent `LocalViewModelStoreOwner`, the session
lasts only as long as the composition. After process recreation, the owner restores any available
saved state and chat starts a fresh session.

### Chat voice input

Chat offers dictation and voice mode when the engine is available. Disable both with
`AgentChatConfig(voiceEnabled = false)` and set the language with `voiceLanguageTag`
(BCP 47, default `en`). Register `single<SpeechRecognizer> { recognizer }` in Koin to use
a custom backend such as Whisper. Without that registration, chat uses `KoreSpeech.recognizer()`,
which includes the web engine when the browser supports it.

Dictation appends text to the draft and preserves keyboard edits. Voice mode sends each phrase
when you finish speaking, preserves the draft and pauses throughout the turn, including manual
tool confirmation. Canceling, clearing, minimizing or closing chat stops capture. For a custom UI,
call `AgentChatViewModel.onChatHidden()` on the UI thread when you hide or unmount it.

- **Android.** Declare `android.permission.RECORD_AUDIO` in the app manifest or check that the
  merged manifest includes it from the backend. With Whisper, create
  `AndroidMicrophonePermission(activity = activity)` in `onCreate` and call `request()` from a
  user action before sending `StartDictation` or `EnableVoiceMode`.
- **iOS.** Include `NSMicrophoneUsageDescription` in `Info.plist` and use
  `IosMicrophonePermission.request()` before listening with Whisper. Include
  `NSSpeechRecognitionUsageDescription` and request speech recognition access if the engine
  uses Apple’s Speech framework. Whisper uses the microphone through AVFoundation.
- **Web.** The browser requests permission when recognition starts and may use a remote service.
  Text input remains available if the engine fails or the user denies permission.

To request permission from chat, replace the `input` slot of `AgentChatScaffold` and intercept
both start intents, or request permission from an app control before opening chat. If the app
delegates permission to a custom engine, the engine must request it when opening
`SpeechRecognizer.listen` and emit `SpeechError.PermissionDenied` if the user denies it.

### Manual setup

Apply KSP and declare `com.keltam.kore:kore` in `implementation` (JVM) or `commonMain` (Multiplatform).
Add the same version of `com.keltam.kore:kore-compiler` to `ksp` or `kspCommonMainMetadata`, respectively.
In modules with repositories, also add the same version of `com.keltam.kore:kore-sync` to `implementation`
(JVM) or the dependencies of `commonMain` (Multiplatform). On Multiplatform, add
`build/generated/ksp/metadata/commonMain/kotlin` to the `commonMain` sources and make Kotlin compilations
and other KSP tasks depend on `kspCommonMainKotlinMetadata`. The [test modules](fixtures/README.md)
show this setup.

Pass `kore.moduleId` in each module and `kore.app=true` and `kore.package` in the app so KSP
generates `koreModules` and `startKore` at compile time. See [KSP options](doc/processor.md#ksp-options).

Keep these runtime rules in mind.

- **Desktop.** On Desktop (JVM), `kore` includes `kotlinx-coroutines-swing` at runtime. This makes
  `Dispatchers.Main` the Swing event thread that Compose Desktop uses. The app needs no extra dependency.
  A JVM app that needs a different `Dispatchers.Main` must exclude that dependency.
- **Threads.** The view model runs on the `main` dispatcher from its `DispatcherProvider` (the app’s main thread).
  You can send intents and read state from any thread. Change state and substates on `main`.
  See the `KoreViewModel` KDoc for the full rule.
- **`setUiState { }`.** The reducer can run more than once. Keep it pure and free of suspending calls.
  Await results first, as in `val items = repository.load(); setUiState { copy(items = items) }`.
- **Uncaught errors.** The runtime catches errors that escape an `@Action` and prints their stack traces
  by default. Use `UncaughtIntentErrors.install { }` to send them to a crash reporter or custom log.
  Kore also reports a `CancellationException` from a source other than intent cancellation, such as
  an expired `withTimeout` inside the action. It skips intent cancellation. To display errors, call
  `UncaughtIntentErrors.collect { }` once at the UI root. Kore keeps only the latest pending error
  and delivers it to a single collector.
- **Effects.** Handlers process effects one at a time in send order. A suspending handler, such as
  navigation, delays the next effect without canceling it. Use a `UiSubstate` for content that a
  new value replaces, such as a dialog or snackbar. Kore buffers up to 64 unreceived effects.
  On overflow, it drops the new effect and reports the drop to `UncaughtIntentErrors`.

Kore applies Mokkery by default with Kotlin 2.5.x. With other versions, it warns once per build and skips
Mokkery. For unit tests in apps with AGP 9 built-in Kotlin, declare
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` in the root `plugins` block.

In CLI-generated projects, `new repository` puts shared model builders in `fixture` for the
`data` and `ui` tests. `new usecase` puts any `Params` and `Result` builders next to the use case
test in `domain`’s `commonTest` source set. Tests exercise real view models and use cases and mock
external interfaces.

Use `com.keltam.kore:kore-test` for view model tests. Construct the view model inside
`runKoreTest { }` so it picks up the test dispatcher from `KoreDispatchers.provider`.
Kore leaves `Dispatchers.Main` untouched. If the code under test or any of its dependencies uses
`Dispatchers.Main`, you may need to set it with `Dispatchers.setMain`.

When constructing a view model by hand, call `bindKoreIntents` with the dispatcher that KSP generates
for the `@KoreModel` class (`dispatch<ViewModel>Intent`). Without this binding, intents wait indefinitely.
Kore reports the missing binding once through `UncaughtIntentErrors` five seconds after the first intent.
The `awaitIdle` timeout message also points to this cause.

In CLI-generated projects, `./gradlew desktopTest testAndroidHostTest` runs common tests, exercises
real screens with Compose and Mokkery and checks Android startup with Robolectric.
`new repository` generates `*RepositoryIntegrationTest` to exercise the real in-memory store.
`new api` generates `*RemoteDSIntegrationTest` to test the remote data source and mapper with
`fakeHttpClient`, whether or not the feature has a repository.

See [Unit, UI and integration tests](doc/testing.md).

### The Compose layer

For each `@KoreScreen`, KSP looks for the `@KoreModel` class `<X>ViewModel` in the same package.
Name the function `<X>Screen` for screens, dialogs and sheets alike. Use `Stateful<XViewModel> { … }`
inside it. Give every parameter a default value and omit the view model from the parameter list.

`Stateful` reuses the back stack entry’s view model when both the `ViewModelStoreOwner` and the
exact class match. Otherwise, `Stateful` looks up the view model in Koin, except in previews.

Inside the block, use `uiState()`, `execUiIntent(intent = intent)`, `OnUiEffect { }`, `isLoading()`
and the substate interactors (`uiSubstate<T>()`, `uiSubstateIsEnabled<T>()`, `UiSubstateIsEnabled<T> { }`,
`enableUiSubstate`, `disableUiSubstate<T>()`, `disableAllUiSubstates()`). `OnInit { }` runs once per view model.
If the screen leaves the composition before the block finishes, Kore retries it on the next visit.

This example uses the `KoreNavigation` instance that Kore registers in Koin when the app includes
`kore-navigation` and `kore-driver`. The effect handler calls `back()` on the default host.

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

- **Substates.** `DialogUiSubstate`, `BottomSheetUiSubstate` and `FlexModalUiSubstate` (a dialog in a wide
  window and a bottom sheet in a narrow one) show their content while the substate is enabled.
  Call `dismiss()` to close it. The base `ModalUiSubstate` renders where you declare it.
  Put `SnackbarHostUiSubstate` in the `snackbarHost` of a `Scaffold` to queue snackbars and show one
  at a time. Kore leaves the theme and visual components to the app. Supply the content for each,
  including the snackbar.
- **Global substates.** At the UI root, use `GlobalUiSubstate(substates = { … }) { … }` to declare
  once how to render substates that any screen can show, such as an error or an expired session.
  Each `Stateful` renders them with its own ViewModel. The ViewModel enables them like any other
  substate with a call such as `ErrorDialog(message = message).enable()`.
- **Previews.** `ScreenPreview(uiState = uiState) { SessionScreen() }` renders the screen without
  a ViewModel or Koin. The preview supplies state and substates and defines what each intent class
  does. It applies no theme, skips `OnInit` and sends nothing to `OnUiEffect`.
- **`OnInit` after process recreation.** Like state, the initialization flag lives in memory.
  If the system recreates the process, initialization runs again with the new ViewModel.

### Remote data sources

Enable `kore { networking() }` in modules that declare `@RemoteDS` interfaces or `@HttpClientInstance`
functions. For manual setup, add `kore-networking` at the same version as `kore-compiler`.
Configure a Ktor engine per platform. For the example below, apply the Kotlin serialization
plugin in the DTO module and add `ktor-client-content-negotiation` and `ktor-serialization-kotlinx-json`
to the client module for JSON conversion.

```kotlin
// Networking module
@HttpClientInstance
fun notesClient(): HttpClient = HttpClient {
    defaultRequest { url(urlString = "https://api.example.com/") }
    install(plugin = ContentNegotiation) { json() }
}

// Data module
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

Kore generates the implementation and registers a `NotesRemoteDS` factory in Koin. Calls return
`Output.Success` with data or `Output.Failure` with a `NetworkError`. To select a named client,
use the same name in `@HttpClientInstance(name = "status")` and `@RemoteDS(client = "status")`.
At compile time, KSP checks client registrations across the modules the app loads.

The command `kore new api profile Profile` generates the `@RemoteDS` interface, model, DTO and mapper.
`<X>RemoteDSIntegrationTest` tests the GET request, mapping and an HTTP error with `fakeHttpClient`.
See the [HTTP client guide](doc/guide.md#6-http-clients).

Browser tests for `js` and `wasmJs` in modules that include Ktor need a Karma adjustment.
The browser rejects the `import.meta` expression that Ktor’s kotlinx-io dependency leaves in the test bundle.
Apply the [fix in the testing guide](https://docs.keltam.com/kore/guides/testing/#karma-and-ktor-on-web).

### Speech on Web

The browser may use a remote service for speech recognition. Users can still type in chat
if speech recognition is unavailable.

### Local dictation with Whisper

Add `com.keltam.kore:kore-speech-whisper` to the Android, iOS or Desktop source sets.
Create a recognizer at each platform’s entry point and inject it as a `SpeechRecognizer` into
your shared code. Use `KoreSpeechWhisper.recognizer(config = config)` on iOS and Desktop.
On Android, pass `context` and `config` to `KoreSpeechWhisper.recognizer`.

Keep one recognizer per app. Call `prepare { progress -> … }` on the Whisper recognizer when you
enable speech, or let
`listen(languageTag = "en-US")` start preparation and emit `SpeechEvent.Preparing`. The engine
uses the base language of each BCP 47 tag. Canceling collection releases the microphone and lets
the download continue. Use `cancelPreparation()` to cancel the download. The next preparation
reuses the file if its size and SHA-256 match.

Use `WhisperConfig` to specify a multilingual `WhisperModel` with a URL, size and SHA-256 and to
choose a private cache directory. By default, Whisper downloads Small Q5_1 on Android and iOS
and Large V3 Turbo Q5_0 on Desktop. The cache uses the app directory on mobile and the user’s
cache directory on Desktop. Whisper processes audio locally.

- **Android.** The backend manifest declares `RECORD_AUDIO`. Create
  `AndroidMicrophonePermission(activity = activity)` during `onCreate` and call `request()` from
  a user action before listening.
- **iOS.** Include `NSMicrophoneUsageDescription` in the app’s `Info.plist` and request access
  with `IosMicrophonePermission.request()`.
- **Desktop.** Whisper supports macOS on Apple Silicon, Windows x64 and Linux x64. For a packaged
  macOS app, include `NSMicrophoneUsageDescription`. If you use App Sandbox, enable the
  `com.apple.security.device.audio-input` audio input entitlement. If the system delivers digital
  silence, the session reports `SpeechError.NoAudio`.

## Development

See the [Kotlin style guide](doc/style.md#configuration). Before submitting changes, run
`./gradlew spotlessApply` and verify the result with `./gradlew spotlessCheck`. If you change
the rules, also run `./gradlew :kore-gradle-plugin:kore-ktlint-rules:test`. The compiler checks
named arguments in production and test code. To test the checker or add argument names, follow the
[E3 procedure](doc/style.md#migrate-arguments-with-e3).

```bash
./gradlew build                    # all targets (iOS only on macOS)
./gradlew build -Pkore.ios=false   # without iOS, like the fast CI job
./gradlew publishToMavenLocal      # test in another project with mavenLocal() (version 0.0.0-local)
```

`kore.ios` accepts only `true` (the default) and `false`. Any other value, such as `ture` or `1`,
fails the build during configuration to avoid silently disabling iOS.

Install these tools locally.

- **JDK 21 or later** to run `gradlew`, such as Temurin or Android Studio’s JBR. Android lint
  requires it because `kore-speech-whisper` targets Java 21. Gradle downloads JDK 17 and 21
  for the toolchains if missing. `KORE_JVM_TOOLCHAIN` in `build-logic` sets the default to 17.
  Both `ci.yml` and `release.yml` install JDKs 17 and 21.
- **The Android SDK** with the `platforms;android-37.1` compile platform. Set `ANDROID_HOME`
  or `sdk.dir` in the untracked `local.properties` file.
- **Chrome or Chromium** for browser tests on `js` and `wasmJs`. Set `CHROME_BIN` if the browser
  lives outside the default path.
- **Xcode** on macOS only, for iOS targets.

The `commonTest` tests run on Desktop (JVM), Android host tests (`testAndroidHostTest` on the JVM
against the Android variant of Kore without Robolectric), `js`, `wasmJs` and, on macOS, iOS.
Android host tests skip the Android `Looper` and `Dispatchers.Main`. The `kore-compose` tests that
render Compose (`runComposeUiTest`) live in `desktopTest` and run only on Desktop.

Upgrading Kotlin, Compose or any dependency with an npm component can leave the `yarn.lock` files
in `kotlin-js-store/` out of sync. The `js` and `wasmJs` builds then fail until you regenerate them.
Run `./gradlew kotlinUpgradeYarnLock kotlinWasmUpgradeYarnLock` and commit the changes in `kotlin-js-store/`.

[CI](.github/workflows/ci.yml) runs `build` without iOS on a self-hosted Mac for each PR, each push to `main`
and each manual run. It also runs `publishToMavenLocal` and checks POMs, `.module` files and the plugin
marker. Each published module needs its own description in `build.gradle.kts`.
The `build-macos` job runs only when you trigger CI manually and includes iOS. Releases also test iOS.
The [site workflow](.github/workflows/pages.yml) publishes the guide from `main` under `kore/` in
the public `keltam-labs/docs` repository.

If a Gradle job fails, the run’s *Summary* tab keeps test reports as a `test-reports-<job>` artifact
for seven days. The release workflow does the same.

[Dependabot](.github/dependabot.yml) checks for updates monthly. It groups GitHub Actions in one PR
and Kotlin, KSP, kctfork, Compose Multiplatform, AGP, the Gradle wrapper and foojay in another.
Ktor has its own group. If a Kotlin update changes npm dependencies, regenerate the `yarn.lock` files
on the PR branch as described above so CI can pass. Keep `gradle/actions/setup-gradle` on v5
and review major updates manually.

### Publish a release

A `vX.Y.Z` tag on a commit from `main` publishes all artifacts at version `X.Y.Z`.
The [release workflow](.github/workflows/release.yml) runs the Gradle publish job on macOS to include iOS.
Before each tag, add a `## [X.Y.Z] - YYYY-MM-DD` section to both versions of the
[changelog](CHANGELOG.md) in a PR to `main`. Move the changes from “Unreleased” (“Sin publicar”
in Spanish) to that section, leave “Unreleased” empty and update the links at the end.
In the same PR, set `var version` in `cli/cli.go` to `X.Y.Z`.
Create an annotated tag on the latest `main`.

```bash
git switch main && git pull --ff-only && git tag -a vX.Y.Z -m "Kore X.Y.Z" && git push origin vX.Y.Z
```

The workflow fails before compilation if the tag does not match `vX.Y.Z` exactly (no suffixes
such as `-rc1`), the commit is outside `main` or the CLI version differs from `X.Y.Z`. In these
cases, the workflow publishes nothing. Delete the tag with
`git push origin :refs/tags/vX.Y.Z && git tag -d vX.Y.Z`.

After Gradle publishes its artifacts, the `cli-release` job creates the GitHub Release if needed,
attaches the binaries and publishes `cli/vX.Y.Z` for `go install`. When creating the release,
it uses `Kore X.Y.Z` as the title and the matching section of the English `CHANGELOG.md`
as release notes. If the section is missing, the job fails when it tries to create the release.

GitHub lets the active release finish and queues at most one more. If you push two tags during another upload, GitHub cancels
the earlier pending run and you need to restart it.

`./gradlew publish` (the `PublishToMavenRepository` tasks) refuses to upload if credentials
are missing, `kore.version` does not match `X.Y.Z` or `kore.ios=false`. Credentials come from
a single source. GitHub Actions uses `GITHUB_ACTOR` and `GITHUB_TOKEN`. Local builds use
`keltam.gpr.user` and `keltam.gpr.token` from `~/.gradle/gradle.properties`. The `build` and
`publishToMavenLocal` tasks skip those publishing tasks and need no credentials.

The release builds and tests everything before uploading the first artifact. Uploads are
non-atomic. A failure halfway through, such as a network interruption, leaves only some
artifacts at version `X.Y.Z`. GitHub Packages rejects duplicate versions, so *Re-run failed jobs*
fails on the first artifact that already exists. Choose either recovery path.

- Delete version `X.Y.Z` from each package that uploaded successfully in GitHub Packages.
  On the package page, open *Package settings* › *Manage versions*. Then rerun the workflow.
- Skip that version. In a new commit on `main`, bump `var version` in `cli/cli.go` to the next
  patch version and add a section for it to both `CHANGELOG.md` and `CHANGELOG.es.md`.
  Then create the annotated tag `vX.Y.(Z+1)` on that new commit and push the tag.

## Commercial license

Kore is proprietary software. Use requires a commercial subscription that includes updates and support.
See the [license](LICENSE). Contact hello@keltam.com.
