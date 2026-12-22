# Changelog

[Español](CHANGELOG.es.md)

This project follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
[Semantic Versioning](https://semver.org/).

## [0.3.1] - 2026-12-22

### Changed

- Kore is free to use under a source-available license. The repository is public and
  you can install the CLI without setting `GOPRIVATE`.

## [0.3.0] - 2026-12-21

### Added

- `KoreDriver.route` and `kore_route` report direct access, the destination argument schema when
  direct access is available, and the shortest allowed intent path with the host for each step.
  `spec()` and `kore_spec` filter screens and actions according to driver exclusions and policy.

- `kore-spec` shares the typed v4 model across the compiler, runtime, navigation and driver. The JSON format stays the same.

- The CLI generates desktop screen tests with Compose and Koin, Android startup tests with
  Robolectric and integration tests with real in-memory stores or `fakeHttpClient`. `kore new api`
  tests the generated implementation and mapper in `<X>RemoteDSIntegrationTest`. The generated
  CI workflow runs all three levels.
- The Kore plugin applies Mokkery 3.7.0 to KMP, JVM and Android tests with Kotlin 2.5.x.
  With AGP 9 built-in Kotlin, declare `id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` at the root.
  Use `kore { mocks = false }` to disable it per module. The CLI generates tests with mock repositories and
  data sources. Builders shared by `data` and `ui` live in `fixture`. Builders for `Params` and `Result`
  live alongside the test in `domain`.
- Kore publishes `com.keltam.kore:kore-named-arguments` and `com.keltam.kore:kore-ktlint-rules`
  with the Kore version. The plugin configures Spotless if no Kotlin format exists.
- `@KoreTheme` marks the design system theme that `kore new screen` applies to new screen previews.
  KSP checks its signature and allows one per module. `kore init` always generates the app root
  with `MaterialTheme`. To use your theme, change it in `App.kt`.
- `kore_screen` includes descriptions of each visible screen and the destinations in
  `intents[].navigatesTo`. The `type` schema in `kore_navigate` describes navigable destinations.
- `kore-speech` supports a configurable wake word, including greetings and multiword names.
- The wake word detector enters `AwaitingCommand` when it hears the phrase alone and starts
  waiting for a command.
- Whisper supports local wake word detection on Android, iOS and Desktop. It shares the voice
  filter and read limit with dictation, prepares the model when it detects speech and transcribes
  without a prompt. If it hears the phrase alone, it waits up to three seconds for the command
  to start. It joins segments across short pauses and stops listening if Whisper keeps failing.
- `SpeechAudio` and optional audio in `SpeechEvent.Final` and `SpeechEvent.Partial`. For dictation,
  Whisper returns PCM from the last window it transcribes (up to 30 seconds). For wake words,
  the partial event carries the phrase segment. The final event adds the segments that contribute
  to the recognized command. Whisper skips windows without speech. The detector exposes audio in
  `AwaitingCommand` and `WakeWordMatch`. Dictation and voice mode updates also carry audio when
  the engine provides it. `SpeechAudio.size` gives the sample count and `toShortArray()` returns a copy.

### Changed

- `Handled.effects` changes from `List<UiEffect>` to `List<KoreDriverEffect>`. `kore_dispatch` keeps the type
  and adds `content` for serializable effects when encoding succeeds and the destination is allowed.

- `KoreDriver.screens()` returns typed screens and `dispatch` distinguishes `Rejected` from `Handled` with typed errors.
  Use `KoreHostKey` for `dispatch` and `back`, and `history().first()` to read the history `Flow`.
  `KoreDriverScreen` drops `hostName`. Kotlin includes unnamed hosts, while tools expose names through `kore_screen`.
  `call(name, arguments)` accepts only `JsonElement` and defaults to an empty object. Tool JSON stays the same.

- Chat dictation and voice mode default to English (`en`). For Spanish, set
  `AgentChatConfig(voiceLanguageTag = "es")`.
- **Kotlin formatting is mandatory by default.** If neither the module nor the root declares a
  Kotlin format in Spotless, Kore adds its own and enforces it in `check` and `build`, even if you
  use Spotless for other formats. To defer formatting in a module, use `kore { formatting = false }`.
  To migrate, remove that option, run `./gradlew spotlessApply` and review the diff.
- **E3 is on by default.** With Kotlin 2.5.x, nonexempt positional arguments prevent production
  and test code from compiling. Use `kore { namedArguments = false }` to disable the check per module.
  To migrate, run `./gradlew koreNameArguments`, then `./gradlew spotlessApply`, review the diff
  and remove the override. With other Kotlin versions, Kore warns once per build and skips E3.
  The migration task requires 2.5.x.
- CLI templates pass `spotlessCheck` directly in the generated workflow.
- `kore init` and `kore new` require Kore 0.3.0 or later and support development versions `0.0.0-*`.
- **Breaking change.** `<X>Screen` no longer takes a ViewModel or supports overloads.
  KSP resolves the `@KoreModel` class `<X>ViewModel` in the same package. Use `Stateful<XViewModel> { … }`
  in place of `Stateful(handlerFactory = …)`. In `koreDestination`, content changes from
  `@Composable (VM) -> Unit` to `@Composable () -> Unit`. Only the overload that takes `registry`
  requires `@OptIn(KoreInternalApi::class)`.
- **Breaking change.** `@Action` and `@KoreScreen` drop `description`. Move the text to
  `@Description` on the intent class and route class, respectively.
- The Kore spec moves to `schemaVersion: 4` and keeps `intents[].description` without `action.description`.
- Shared Whisper preparation downloads, verifies and loads the model. Canceling wake word detection
  releases the microphone even while loading continues. `cancelPreparation()` cancels the shared task.
- Voice mode grants a fresh `finalTimeout` when it requests a stop after `Transcribing`.
  Dictation keeps the deadline that starts with the first transcription signal.
- The CLI generates component and app tests with English names in backticks, without underscores,
  in the form “Given … when … then …”.
- `SpeechEvent.Final` and `SpeechEvent.Partial` keep the one-argument constructor from 0.2.0.
  Adding `audio` changes the signature of `copy`. Recompile consumers that call it.
- The final wake word transcript can reconstruct the greeting and name to identify a command
  that follows. The audio retains the original recording.
- Whisper identifies recoverable inference failures by type.
- Speech and networking use Kotlin’s default web hierarchy. Networking configures Darwin when
  Kotlin creates `iosMain`.
- Direct use of `KoreModuleHint`, `KoreManifest`, `KoreIntentDecoder`, `koreGraphSpec`, `koreAppSpec`
  and `startKoreMcp` requires `@OptIn(KoreInternalApi::class)`. KSP and the Gradle plugin include
  the opt-in in generated code.

### Fixed

- Spec assembly removes `action.description` from older modules. The `kore_dispatch` approval
  prompt identifies intents without descriptions by type.
- Voice mode requests a final result on silence even when a segment-based engine recognizes speech
  below the threshold. It also delivers new audio for partial results with repeated text without
  extending the pause.
- Whisper holds a possible wake word match and delivers the command immediately if both arrive
  in the same segment. It keeps up to 20 seconds of PCM and 32 subsequent segments in order.
  Only after rejecting the candidate does it resume searching with the two most recent segments.
  If the queue overflows before confirmation, it drops pending audio and ignores ongoing speech
  until the next pause. If the phrase arrives alone, Whisper starts a fresh three-second window.
  An overflow while waiting for or capturing the command immediately releases the microphone
  and ends listening with `SpeechError.Failed`.
- Canceling inactive chat dictation preserves voice mode listening and partial text.
- `safeApiCall` propagates the original exception when it contains a nested `Error`, even in a
  DTO mapper. It keeps the existing handling of `fetch` rejections on Web.
- Dialogs and sheets dismiss on the current ViewModel. Changing the handler or substate class
  clears the previous modal’s pending dismissal animation and open state.
- New snackbars use the individual duration in effect when they enter the queue.
- The generated `fixture` module depends on `kore-output` so a fake repository can also compile
  when its domain interface returns `Output`. Both `kore init` and `kore new repository` add
  `kore-output` to the catalog if missing. When you create another repository, the CLI also adds
  the dependency to `fixture` modules that earlier versions generated.
- The MCP bridge closes the session and reconnects if sending a response times out.
- The MCP guide distinguishes navigation errors from dispatches with partial results.
  The spec reference explains that omitting `client` selects the default HTTP client.
- The `kore.json` schema accepts an empty `mcp.module`, rejects reserved segments in `basePackage`
  and supports validation of `web.basePath` with Go’s regular expression engine.
- KSP reports errors in a `@KoreModel` constructor, its actions and intent coverage together.
- KSP detects ViewModels with inaccessible enclosing declarations and dispatch name collisions
  in the same package. The diagnostic identifies the affected declarations.
- Generated calls for queued repositories name the arguments that follow a `vararg`.
- KSP rejects context parameters in `@Single`, `@Factory`, `@HttpClientInstance`, `@Action`,
  `@KoreScreen` and `@KoreShell` functions.
- KSP rejects whitespace-only names in `@Single`, `@Factory`, `@HttpClientInstance` and `@Named`.
  An empty string still indicates a registration without a qualifier.

## [0.2.0] - 2026-12-13

### Added

- The `Design` layer holds the theme and shared components. Kore checks dependencies across modules.
- Kore validates the design system in `ui`, `app` and `design` with configurable levels.
  Use `@OutsideTheme` with a reason to declare an exception.

### Changed

- Kore infers `Design` for `:core:design` in place of `Core`. This breaking change can cause
  dependency errors or enable theme validation in existing builds. To keep the previous layer
  and disable validation in that module, use the following configuration.

  ```kotlin
  import com.keltam.kore.gradle.KoreLayer
  import com.keltam.kore.gradle.KoreModuleCheck

  kore {
      layer(KoreLayer.Core)
      designCheck = KoreModuleCheck.Off
  }
  ```

## [0.1.0] - 2026-12-12

First commercial release from `keltam-labs/kore`. The Maven group, Gradle plugin ID and Kotlin packages
use `com.keltam.kore`. The guide lives at <https://docs.keltam.com/kore/>.

### Added

- MVI ViewModels with intent dispatch generated from `@KoreModel` and `@Action`, plus Compose integration.
- Feature modules with presentation, domain and data layers and structural checks.
- Navigation with typed routes, graphs, shells, hosts and deep links on Android, iOS, Desktop and Web.
- App signals for communication between ViewModels through `AppSignal` and `onSignal`.
- Typed results with `Output<T, E>` for data and app errors.
- Per-key repository queues with controls for concurrency and coordination across instances.
- HTTP data sources with Ktor, implementations for `@RemoteDS` and mapping with `@DtoMapper`.
- Koin injection for ViewModels, use cases, repositories, data sources and declarative registrations.
- Automatic discovery of features and registrations across modules without manual lists.
- The Kore spec describes the app and generates documentation and diagrams with `kore docs`.
- The CLI provides `kore init` and `kore new` to create projects and layer components.
- An embedded agent with per-tool permissions, an in-process driver and an MCP server for debuggable apps.
- Dictation and voice mode with browser recognition or Whisper on Android, iOS and Desktop.
- `kore-test` for ViewModel tests with virtual time and `fakeHttpClient` for offline HTTP tests.

[0.3.1]: https://github.com/keltam-labs/kore/releases/tag/v0.3.1
[0.3.0]: https://github.com/keltam-labs/kore/releases/tag/v0.3.0
[0.2.0]: https://github.com/keltam-labs/kore/releases/tag/v0.2.0
[0.1.0]: https://github.com/keltam-labs/kore/releases/tag/v0.1.0
