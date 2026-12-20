# Processor test modules

Two unpublished Gradle modules exercise Kore as a consumer project does. The feature module
(`:fixtures:feature`) declares a `@KoreModule`. The app module (`:fixtures:app`) lists it in `@Kore`.
Both configure the processor in `kspCommonMainMetadata`. CI checks behavior beyond the processor's JVM tests.

- All targets (Android, iOS, Desktop, `js` and `wasmJs`) see and compile the code KSP generates in `commonMain`.
- The app reads the compiled feature manifest and validates its HTTP client requirements.
- `NotesRemoteDS` uses the app's default client and converts the DTO to the feature model with `@DtoMapper`.
  `StatusRemoteDS` uses the named client. Both tests use `fakeHttpClient`.
- Koin resolves the use case, the repository through its interface and the data sources. This includes a custom
  annotation that the app reads from the compiled feature. Koin respects the `@Single` and `@Factory` lifetimes.
- `HomeScreen` uses `Stateful<VM>` from `kore-compose` and compiles alongside the generated code on each target.
- At runtime, the generated registrations create the ViewModels for both modules. Their intents reach each
  `@Action`. The `WiringTest` in `commonTest` runs on every target.

The `kore.kmp-fixture` convention shares targets, generated sources and task dependencies. Each module applies
KSP and declares the processor in `kspCommonMainMetadata`. The app's `karma.config.d` configures browser tests
for a module that includes Ktor. See [Remote data sources](../README.md#remote-data-sources).

The script `.github/scripts/check-agent-chat-consumers.sh` copies the sources in `agent-chat-consumer` into
two desktop apps. After `./gradlew publishToMavenLocal -Pkore.ios=false`, both apps use the published plugin
and register their own model client. The automatic setup discovers the chat hint and calls `startKore`.
The manual setup excludes the chat hint from discovery and calls `startKoin` with `koreModules` for the app
registrations and `AgentChatKore().koinModule` for the chat. The test mounts Notes, approves an intent dispatch
from the chat and checks that the driver can operate only the Notes screen.
