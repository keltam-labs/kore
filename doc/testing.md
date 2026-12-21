# Unit, UI and integration tests

[Español](testing.es.md)

| Level | What it checks | Location | Class | Tools | What to replace | Gradle task |
|---|---|---|---|---|---|---|
| Unit | A type’s state, effects or result | The module’s `commonTest` | `NotesViewModelTest` | `runKoreTest`, Mokkery, `kotlin.test` | External interfaces. Keep real use cases | `desktopTest` or `testAndroidHostTest` |
| UI | Interactions and content on the real screen | `ui/src/desktopTest` | `NotesScreenTest` | `runComposeUiTest`, Koin and Mokkery | Repositories or data sources outside the screen | `desktopTest` |
| Android UI | Startup, resources and root configuration | `apps/main/src/androidHostTest` | `AndroidAppTest` | Robolectric and JUnit 4 | Android environment on the JVM | `testAndroidHostTest` |
| Integration | The real data layer, starting at the repository or remote data source | `data/src/commonTest` | `NotesRepositoryIntegrationTest` or `NotesRemoteDSIntegrationTest` | `runTest`, `fakeHttpClient` and MockEngine | External server. Use an in-memory database if applicable | `desktopTest` or `testAndroidHostTest` |

In a CLI-generated project, `./gradlew desktopTest testAndroidHostTest` runs unit, UI and integration tests.
Tests in `commonTest` also run on the module’s other targets. In the JVM sample
`samples/desktop`, tests live in `src/test`. Run them with
`./gradlew :samples:desktop:feature:notes:test :samples:desktop:app:test`.

## Unit tests

With `kore-test`, you can test a `KoreViewModel` in `commonTest` on any platform. Kore uses the
same library in its own tests. Inside `runKoreTest { }`, Kore runs coroutines on a test dispatcher.
Wait for pending intents with `awaitIdle` or for a specific condition with `awaitCondition`.
Both helpers throw `AssertionError` on timeout. Use `collectUiEffects` to check which effects the
view model sent and in what order.

## What to test and what to replace

Use the real type under test. Mock external interfaces such as repositories, data sources and services with Mokkery.
To test a view model, create its real use cases and inject mocks into their constructors.
For a use case, call its single `invoke` and check the result and the calls to the repository.
For a repository, replace its data sources. Test mappers as pure functions without mocks.

`kore new repository` puts shared model builders in `fixture` for the `data` and `ui` tests.
Each use case keeps its `Params` and `Result` builders next to its test in the `domain` module’s `commonTest`.
Each builder provides defaults that a test can override, as in `buildNote(text = "Water plants")`.
Create each mock in the test that defines its behavior.

## Dependencies

With Kotlin 2.5.x, the Kore plugin configures Mokkery 3.7.0 for KMP, JVM and Android tests.
If AGP 9’s built-in Kotlin falls outside the 2.5.x range, declare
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
`advanceTimeBy` and test dispatchers without an extra dependency. Use the same version of
`kore-test` and `kore`. Calls to `bindKoreIntents` require an opt-in to `KoreInternalApi`.
The CLI adds `@file:OptIn(KoreInternalApi::class)` to the generated test file.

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
2. **Create the view model inside the block.** It reads `KoreDispatchers.provider` at construction and keeps
   that provider for its lifetime. A view model you create outside the block, for example in a test class property,
   uses the platform dispatchers by default.
3. **`bindKoreIntents`** connects intent dispatch to the `dispatch<ViewModel>Intent` function Kore generates
   for each `@KoreModel`. The function is `internal`, so tests in the same Gradle module can call it.
   In the app, the generated Koin module makes this connection. Bind once per view model.
   Without `bindKoreIntents`, intents stay pending. Five seconds after the first intent, Kore sends one
   warning to `UncaughtIntentErrors`. The `awaitIdle` message also suggests checking the binding.
4. **`collectUiEffects(handler = viewModel)`** returns a list that collects effects in order until the test ends.
   Effects appear as soon as the view model sends them, without advancing the clock. The list immediately receives
   any buffered effects. The buffer holds 64 pending effects. When it fills up, Kore drops incoming
   effects and reports the loss to `UncaughtIntentErrors`. Don’t also call `viewModel.collectUiEffects { }`.
   The two collectors would split the effects between them.
   The collector uses `UnconfinedTestDispatcher`, an experimental coroutines API. `kore-test` handles the opt-in,
   so the test needs no `@OptIn` for this call.
5. **`execUiIntent`** sends the intent just as the screen does. With the `runKoreTest` dispatcher, it runs
   immediately until the first suspension, without advancing the clock.
6. **`awaitIdle(owner = viewModel)`** waits until the view model has no pending intents. Kore counts each intent
   from dispatch until its coroutine finishes. This includes child work such as `coroutineScope { launch { } }`
   and `awaitAll`, as well as any intents the action sends to the same view model. Then check `uiState`,
   substates or the effects you received.
7. **`verifySuspend`** checks the call after the intent finishes. For independent work, wait for an observable
   state change with `awaitCondition` and verify the call once.

To test navigation, call `collectNavigation(viewModel = viewModel)` before sending the intent.
On the returned `NavigationAssertions` object, call `assertNavigated`, `assertBack`, `assertBackTo`
or `assertReplacedAll` in the order you expect. Each successful assertion removes the first pending
command. Finish with `assertNoNavigation()` to check that none remain.

## Waiting

| Function | Waits for | Timeout (10 s by default) |
|---|---|---|
| `awaitIdle(owner = viewModel)` | No pending intents in the view model | Throws `AssertionError` with “`SessionViewModel` still has pending intents after waiting 10s (did you forget to call bindKoreIntents?)” |
| `awaitCondition { condition }` | The condition to hold, checking every 5 ms | Throws `AssertionError` with “awaitCondition was not satisfied after waiting 10s” |

Use `awaitIdle` for most tests. If the view model starts a separate `Flow` subscription or `onSignal`
handler in `viewModelScope`, use `awaitCondition` to wait for an observable change. You can also use
it to wait for an error to reach `UncaughtIntentErrors`. Both helpers let you set a timeout, as in
`awaitIdle(owner = viewModel, timeout = 2.seconds)`.

Each helper returns immediately if its condition already holds. Otherwise, it uses `Dispatchers.Default`
to measure the timeout in real time. This gives work on other threads time to finish, for example when
a repository calls `withContext(context = Dispatchers.Default)`. A timeout on the virtual clock could
expire immediately. While the test waits, `runTest` can advance that clock past a view model timer.

## Timers

`viewModelScope` runs on the test dispatcher. Timed substates (`enable(duration = …)`), `singleJobHandler()`
and calls to `delay` on that dispatcher use virtual time. Control them with `advanceTimeBy` and `runCurrent`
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

This example assumes that `Save` enables `Saved` for two seconds. `advanceTimeBy` stops just before running
work scheduled at the target time, so the test advances 2,001 ms to include the two-second mark.
Check the substate before calling `awaitIdle` or `awaitCondition`. If the intent never suspends,
check it immediately. While you wait, `runTest` can advance the clock past the timer.

`enable()` uses the value’s concrete class as its slot even when you declare the value as a supertype.
Observe that concrete class (`EditorUiSubstate.Saved`). To use a supertype slot, call
`enableUiSubstate(kClass = Supertype::class, value = value)` in the view model and observe the supertype in the test.

## Uncaught errors

Kore starts intents in arrival order. If one action suspends, the next can start while it waits.
An uncaught error in an `@Action` doesn’t fail the test by itself or stop other intents. Kore reports
it to `UncaughtIntentErrors`, which prints the stack trace by default. This includes a timeout inside
an action while its coroutine is active. Canceling the intent itself doesn’t count as an error.

To check errors, install a recorder and remove it after the test. Tests share `UncaughtIntentErrors`,
so run tests that change the recorder sequentially. The list below assumes errors arrive one at a time.
Use a thread-safe recorder if several threads can report errors at once.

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
  `StandardTestDispatcher`. Use the same `testScheduler` as `runTest` but a separate dispatcher.
  Restore the provider afterward.
- **`runTest` runs all remaining work on the test clock when the block ends.** A `viewModelScope` coroutine
  that repeats a `delay` forever, such as a poller, prevents completion. Cancel the scope first with
  `viewModel.viewModelScope.cancel()` using the AndroidX extension.
- **The process shares one `KoreDispatchers.provider`.** Run tests that change it in sequence within a process.

## Testing the screen

`kore new screen` generates a view model test and a screen test. Declare constants in `<X>Tags` next to `<X>Screen`.
A tag identifies a Compose control and stays outside the MVI contract. Use lowercase `<screen>.<element>`,
such as `notes.add`. Include the stable ID for repeated rows, as in `notes.delete.1`.
Apply `Modifier.testTag(tag = NotesTags.ADD)` to the button. Use text to check what users see.
Tags stay the same across translations.

Each component declares tags for its own controls. Kore chat keeps its buttons and input field private and
exposes no tags. `AppChatTest` uses the button text and the field’s accessibility description. Review those
selectors when the language changes.

Import `androidx.compose.ui.test.v2.runComposeUiTest` so Compose queues test coroutines.
`Stateful<VM>` reuses a navigation entry’s view model only when the `ViewModelStoreOwner` and
exact class match. Otherwise it calls `koinViewModel`, except in `ScreenPreview`, which supplies
preview data directly.

In the feature module’s `commonTest` source set, write a helper for each view model. Have it create
the view model with a `SavedStateHandle`, real use cases and a Mokkery repository mock. Then call
`bindKoreIntents` with the dispatch function KSP generates. Share the helper between the unit and
screen tests, as the desktop sample does with `notesViewModel(repository = repository)`.
Only the screen test registers this instance in Koin and closes Koin in `@AfterTest`.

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

`waitForIdle()` waits for Compose. For a view model coroutine, use `waitUntil` with an observable condition
and a timeout. Don’t nest `runKoreTest` inside `runComposeUiTest`. Run tests that use global Koin in sequence.
`@AfterTest` closes Koin even if an assertion fails.

To check navigation, mount the root with `startKore()` and `setContent { App() }`, click the control
and check the visible destination. The plugin generates `KoreStart.kt` in the app and KSP generates `koreModules`.
Startup loads these modules after the initial configuration. Feature tests use their own Koin module
because they can’t access the app’s startup code.

`kore init` declares Compose UI Test and the desktop runtime in the generated project. For the shared app’s
`androidHostTest`, it adds Robolectric, Activity Compose and JUnit. It enables `isIncludeAndroidResources` in
`withHostTest`. The test mounts `App()` in a `ComponentActivity` and checks that Compose receives the configured
language. Desktop tests cover interactions. Gradle adds these dependencies only to the source sets that need them.
`testing()` adds `kore-test` and keeps Compose and Robolectric out of `commonTest`.

## Data integration

Test the real data layer in `data/src/commonTest`. If you have a repository, start at its contract.
`kore new repository` generates `<X>RepositoryIntegrationTest` with the real in-memory store.
If you use a database, create an in-memory instance per test.

If you don’t have a repository, start with the remote data source. `kore new api` generates
`<X>RemoteDSIntegrationTest` whether or not the feature has a repository. It also adds the comment
`// kore:test api v3` to the interface so the CLI knows which test to generate.

For the `profile` feature, run `kore new api profile Profile` as CI does. To regenerate the test,
run `kore new test profile ProfileRemoteDS --force`. This overwrites the existing test file.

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

Use `fakeHttpClient` to respond offline. It uses Ktor’s `MockEngine`, installs JSON content negotiation
and defaults to `expectSuccess = true`. Close the client in a `finally` block.

For `@RemoteDS(client = "status")`, register the test client with `single(named("status")) { client }`
in a test module or supply it to the named provider. The [named client test](../fixtures/app/src/commonTest/kotlin/com/keltam/kore/fixtures/app/WiringTest.kt#L175)
registers `StatusClientConfig(client = client)` in Koin for the `@HttpClientInstance(name = STATUS_CLIENT)` provider.
