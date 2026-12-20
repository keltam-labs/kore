# Unit, UI and integration tests

[Español](testing.es.md)

| Level | What it checks | Location | Class | Tools | What to replace | Gradle task |
|---|---|---|---|---|---|---|
| Unit | A type’s state, effects or result | The module’s `commonTest` | `NotesViewModelTest` | `runKoreTest`, Mokkery, `kotlin.test` | External interfaces. Keep real use cases | `desktopTest` or `testAndroidHostTest` |
| UI | Interactions and content on the real screen | `ui/src/desktopTest` | `NotesScreenTest` | `runComposeUiTest`, Koin and Mokkery | Repositories or data sources outside the screen | `desktopTest` |
| Android UI | Startup, resources and root configuration | `apps/main/src/androidHostTest` | `AndroidAppTest` | Robolectric and JUnit 4 | Android environment on the JVM | `testAndroidHostTest` |
| Integration | The real data layer, starting at the repository or remote data source | `data/src/commonTest` | `NotesRepositoryIntegrationTest` or `NotesRemoteDSIntegrationTest` | `runTest`, `fakeHttpClient` and MockEngine | External server. Use an in-memory database if applicable | `desktopTest` or `testAndroidHostTest` |

In a CLI project, `./gradlew desktopTest testAndroidHostTest` runs all three levels.
Tests in `commonTest` also run on the module’s other targets. In the JVM sample
`samples/desktop`, tests live in `src/test`. Run them with
`./gradlew :samples:desktop:feature:notes:test :samples:desktop:app:test`.

## Unit tests

Use `kore-test` to test a `KoreViewModel` in `commonTest` on any platform.
`runKoreTest { }` replaces Kore’s dispatchers with a test dispatcher. `awaitIdle` waits for the
ViewModel to finish. `awaitCondition` waits for a condition to hold. Both give a clear error on timeout.
`collectUiEffects` collects effects from the ViewModel. Kore uses this same artifact for its tests.

## What to test and what to replace

Use the real type under test. Mock external interfaces such as repositories, data sources and services with Mokkery.
To test a ViewModel, create its real use cases and inject mocks into their constructors.
For a use case, call its single `invoke` and check the result and the calls to the repository.
For a repository, replace its data sources. Test mappers as pure functions without mocks.

The `fixture` module holds model builders that `data` and `ui` tests share.
Each use case keeps its `Params` and `Result` builders next to its test in the `domain` module’s `commonTest`.
Each builder provides defaults that a test can override, as in `buildNote(text = "Water plants")`.
Create each mock in the test that defines its behavior.

## Dependencies

With Kotlin 2.5.x, the Kore plugin configures Mokkery 3.7.0 for KMP, JVM and Android tests.
For unit tests in apps that use AGP 9’s built-in Kotlin, declare
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` in the root `plugins` block.
With an incompatible Kotlin version, Kore skips Mokkery and warns once per build.
`kore { mocks = false }` turns it off without a warning. Use `kore { testing() }` to add `kore-test` separately.

For manual setup, apply `id("dev.mokkery") version "3.7.0"` to the module and add the following configuration.

```kotlin
// build.gradle.kts in the module with the ViewModels
kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("com.keltam.kore:kore-test:<version>")
        }
        // The test uses bindKoreIntents, which requires this opt-in.
        matching { it.name.endsWith("Test") }.configureEach {
            languageSettings.optIn("com.keltam.kore.KoreInternalApi")
        }
    }
}
```

`kore-test` exposes `kotlinx-coroutines-test` as an `api` dependency. You can use `runTest`, `TestScope`,
`advanceTimeBy` and test dispatchers without an extra dependency. Match the version of `kore`.

## A sample test

```kotlin
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verifySuspend

class SessionViewModelTest {

    @Test
    fun givenOpenSession_whenClose_thenStateIsClosedAndSendsClosed() = runKoreTest {
        val repository = mock<SessionRepository>()
        everySuspend { repository.close() } returns Unit
        val viewModel = SessionViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = repository,
        )
        viewModel.bindKoreIntents { intent ->
            dispatchSessionViewModelIntent(
                viewModel = viewModel,
                intent = intent,
            )
        }
        val effects = collectUiEffects(handler = viewModel)

        viewModel.execUiIntent(intent = SessionUiIntent.Close)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = SessionUiState(open = false),
            actual = viewModel.uiState,
        )
        assertEquals(
            expected = listOf<SessionUiEffect>(element = SessionUiEffect.Closed),
            actual = effects,
        )
        verifySuspend { repository.close() }
    }
}
```

1. **Use `runKoreTest { }` in place of `runTest { }`.** During the block, `KoreDispatchers.provider`
   uses an `UnconfinedTestDispatcher` on the test clock. The block restores the previous provider even if the test fails.
2. **Create the ViewModel inside the block.** It reads `KoreDispatchers.provider` at construction and keeps
   that provider for its lifetime. A ViewModel you create outside the block, for example in a test class property,
   runs on the platform dispatchers.
3. **`bindKoreIntents`** connects intent dispatch to the `dispatch<ViewModel>Intent` function Kore generates
   for each `@KoreModel`. The function is `internal`, so tests in the same Gradle module can call it.
   In the app, the generated Koin module makes this connection. Bind once per ViewModel.
   Without `bindKoreIntents`, intents stay pending. Five seconds after the first intent, Kore sends one
   warning to `UncaughtIntentErrors`. The `awaitIdle` message also suggests checking the binding.
4. **`collectUiEffects(handler = viewModel)`** returns a list that collects effects in order until the test ends.
   Effects appear as soon as the ViewModel sends them, without advancing the clock. The list also receives earlier
   pending effects immediately. Each effect reaches one collector, so avoid a second call to `viewModel.collectUiEffects { }`.
   The collector uses `UnconfinedTestDispatcher`, an experimental coroutines API. `kore-test` handles the opt-in,
   so the test needs no `@OptIn` for this call.
5. **`execUiIntent`** sends the intent just as the screen does. With the `runKoreTest` dispatcher, it runs
   immediately until the first suspension, without advancing the clock.
6. **`awaitIdle(owner = viewModel)`** waits until the ViewModel has no pending intents. Kore counts each intent
   from dispatch until its coroutine finishes. This includes child work such as `coroutineScope { launch { } }`
   and `awaitAll`, as well as further intents it sends. Then check `uiState`, substates or the effects you received.
7. **`verifySuspend`** checks the call after the intent finishes. For independent work, wait for an observable
   state change with `awaitCondition` and verify the call once.

## Waiting

| Function | Waits for | Timeout (10 s by default) |
|---|---|---|
| `awaitIdle(owner = viewModel)` | No pending intents in the ViewModel | Throws `AssertionError` with “`SessionViewModel` still has pending intents after waiting 10s (did you forget to call bindKoreIntents?)” |
| `awaitCondition { condition }` | The condition to hold, checking every few milliseconds | Throws `AssertionError` with “awaitCondition was not satisfied after waiting 10s” |

Use `awaitIdle` for most tests. Use `awaitCondition` for work outside a pending intent. Examples include a
`Flow` subscription or `onSignal` that the ViewModel starts separately in `viewModelScope`, or an error that
reaches `UncaughtIntentErrors`. Both helpers accept a custom timeout, as in `awaitIdle(owner = viewModel, timeout = 2.seconds)`.

Both return without suspending if the ViewModel is already idle or the condition already holds. Otherwise,
they wait in real time on a `Dispatchers.Default` thread. An intent may depend on another thread, for example
when a repository uses `withContext(context = Dispatchers.Default)`. A timeout on the test clock would expire
immediately. While the test suspends, `runTest` advances the test clock, so ViewModel timers can expire.

## Timers

`viewModelScope` runs on the test dispatcher. Timed substates (`enable(duration = …)`), `singleJobHandler()`
and any `delay` in the ViewModel use virtual time. Control them with `advanceTimeBy` and `runCurrent`
without waiting in real time.

```kotlin
@Test
fun givenSaved_whenTwoSecondsPass_thenToastCloses() = runKoreTest {
    val viewModel = newViewModel()

    viewModel.execUiIntent(intent = EditorUiIntent.Save)
    assertTrue(actual = viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())

    advanceTimeBy(delayTimeMillis = 2_001)
    assertFalse(actual = viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())
}
```

Check a timed substate before calling `awaitIdle` or `awaitCondition`. If the intent never suspends, check it
immediately. During a wait, `runTest` skips ahead past the timer.

`enable()` uses the value’s concrete class as its slot even when you declare the value as a supertype.
Observe that concrete class (`EditorUiSubstate.Saved`). To use a supertype slot, call
`enableUiSubstate(kClass = Supertype::class, value = value)` in the ViewModel and observe the supertype in the test.

## Uncaught errors

An error that escapes an `@Action` does not fail the test. The runtime catches it, continues with the next
intent and sends the error to `UncaughtIntentErrors`. By default, it prints the stack trace.
To check the error, install a handler and remove it after the test. All tests share this singleton.

```kotlin
private val errors = mutableListOf<Throwable>()

@BeforeTest fun setUp() = UncaughtIntentErrors.install { errors += it }

@AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()
```

## Dispatcher behavior

- **`runKoreTest` leaves `Dispatchers.Main` alone.** Kore runs `viewModelScope` and intents on the
  `DispatcherProvider`. Your code may use `Dispatchers.Main` directly or through an AndroidX `ViewModel`
  without a custom scope. In that case, call `Dispatchers.setMain(StandardTestDispatcher())` before
  `runKoreTest` and `Dispatchers.resetMain()` afterward. Both APIs are experimental. Add
  `@OptIn(ExperimentalCoroutinesApi::class)` to this test and to any test that uses `UnconfinedTestDispatcher` directly.
- **Coroutines can change threads.** After suspension, a coroutine continues on the thread that resumes it.
  To check what runs on `main`, install a `DispatcherProvider` in `KoreDispatchers.provider` with its own
  `StandardTestDispatcher`. Use the same `testScheduler` as `runTest` but a separate dispatcher. Restore the provider afterward.
- **`runTest` runs all remaining work on the test clock when the block ends.** A `viewModelScope` coroutine
  that repeats a `delay` forever, such as a poller, prevents completion. Cancel the scope first with
  `viewModel.viewModelScope.cancel()` using the AndroidX extension.
- **The process shares one `KoreDispatchers.provider`.** Run tests that change it in sequence within a process.

## Testing the screen

`kore new screen` generates a ViewModel test and a screen test. Declare constants in `<X>Tags` next to `<X>Screen`.
A tag identifies a Compose control and stays outside the MVI contract. Use lowercase `<screen>.<element>`,
such as `notes.add`. Include the stable ID for repeated rows, as in `notes.delete.1`.
Apply `Modifier.testTag(tag = NotesTags.ADD)` to the button. Use text to check what users see.
Tags stay the same across translations.

Each component declares tags for its own controls. Kore chat keeps its buttons and input field private and
exposes no tags. `AppChatTest` uses the button text and the field’s accessibility description. Review those
selectors when the language changes.

Import `androidx.compose.ui.test.v2.runComposeUiTest` so Compose queues test coroutines.
Inside a host, `Stateful<VM>` uses the entry’s ViewModel when the owner and class match.
Outside the host, it calls `koinViewModel`. In the feature module, create the real ViewModel with
`SavedStateHandle`, its real use cases and a Mokkery repository mock. In `commonTest`, define one function
per ViewModel to create it and bind `bindKoreIntents` to the KSP dispatch function. The unit test and the
screen test call that helper, as in `notesViewModel(repository = repository)` in the sample.
Only the screen test registers this instance in Koin and closes Koin in `@AfterTest`.
`ScreenPreview` skips this lookup for previews.

```kotlin
@OptIn(ExperimentalTestApi::class)
class NotesScreenTest {
    @AfterTest
    fun stopKoinAfterTest() {
        stopKoin()
    }

    @Test
    fun givenEmptyList_whenAddingNote_thenShowsNote() = runComposeUiTest {
        val repository = mock<NotesRepository>()
        val note = buildNote(text = "Water plants")
        everySuspend { repository.notes() } returns Output.Success(data = emptyList())
        everySuspend { repository.add(text = note.text) } returns Output.Success(data = note)
        val vm = notesViewModel(repository = repository)
        startKoin { modules(modules = module { viewModel { vm } }) }
        setContent {
            NotesScreen()
        }
        waitUntil(timeoutMillis = 5_000) { vm.uiState.notes is ResourceState.Success }
        onNodeWithText(text = "No notes").assertIsDisplayed()

        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = note.text)
        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft == note.text }
        onNodeWithTag(testTag = NotesTags.ADD).performClick()

        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft.isEmpty() }
        onNodeWithText(text = note.text).assertIsDisplayed()
        verifySuspend { repository.add(text = note.text) }
    }
}
```

`waitForIdle()` waits for Compose. For a ViewModel coroutine, use `waitUntil` with an observable condition
and a timeout. Keep `runKoreTest` outside `runComposeUiTest`. Run tests that use global Koin in sequence.
`@AfterTest` closes Koin even if an assertion fails.

To check navigation, mount the root with `startKore()` and `setContent { App() }`, click the control
and check the visible destination. The plugin generates `KoreStart.kt` in the app and KSP generates `koreModules`.
Startup loads these modules after the initial configuration. The feature module has its own test module
because it lacks the app’s startup code.

`kore init` declares Compose UI Test and the desktop runtime in the generated project. For the shared app’s
`androidHostTest`, it adds Robolectric, Activity Compose and JUnit. It enables `isIncludeAndroidResources` in
`withHostTest`. The test mounts `App()` in a `ComponentActivity` and checks that Compose receives the configured
language. Desktop tests cover interactions. The catalog limits these dependencies to the targets that use them.
`testing()` adds `kore-test` and keeps Compose and Robolectric out of `commonTest`.

## Data integration

Test the real data layer in `data/src/commonTest`. If you have a repository, start at its contract.
`kore new repository` generates `<X>RepositoryIntegrationTest` with the real in-memory store.
If you use a database, create an in-memory instance per test.

Without a repository, start at the remote data source. `kore new api` generates
`<X>RemoteDSIntegrationTest` and the `// kore:test api v3` recipe in the contract.
As in CI, create the API with `kore new api profile Profile` in the `profile` feature.
To regenerate its test, run `kore new test profile ProfileRemoteDS --force`.

Replace the server with `fakeHttpClient`. For the success case, check that `request.method` is
`HttpMethod.Get` and `request.url.encodedPath` is `/items`. Return JSON with
`Content-Type: application/json` and compare `Output.Success` with the expected list of models.
This exercises DTO decoding and the real mapper in the generated `@RemoteDS` implementation.
For an HTTP error, check the error type and response code.

```kotlin
@Test
fun `Given an HTTP error when fetching items then the status code is preserved`() = runTest {
    val client = fakeHttpClient {
        respond(
            content = "",
            status = HttpStatusCode.BadRequest,
        )
    }
    try {
        val remote = ProfileRemoteDSImpl(
            client = client,
            errorMapper = null,
        )

        val result = remote.items()

        val error = assertIs<NetworkError.Http>(
            value = assertIs<Output.Failure<NetworkError>>(value = result).error,
        )
        assertEquals(
            expected = 400,
            actual = error.code,
        )
    } finally {
        client.close()
    }
}
```

### HTTP remote data sources

Use `fakeHttpClient` to respond without network access. If the data source requests
`@RemoteDS(client = "status")`, register the test client in Koin with
`single(named("status")) { client }` or pass it to the provider with that name.
The fixture uses the provider approach with `@HttpClientInstance(name = "status")`.
See the [named client test](../fixtures/app/src/commonTest/kotlin/com/keltam/kore/fixtures/app/WiringTest.kt#L164).
