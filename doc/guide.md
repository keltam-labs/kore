# Using Kore

[Español](guide.es.md)

Build a notes screen with Kore. Start with the MVI contract, handle intents in a ViewModel and
render the screen in Compose. Then set up Koin, split the work between the domain and data layers
and connect a remote data source to an HTTP API.

For Gradle setup, see [Usage in the README](../README.md#usage). For test setup and compile-time
checks, see [Unit, UI and integration tests](testing.md) and [The processor](processor.md).
The [interactive Kore tutorial](https://docs.keltam.com/kore/tutorial/) walks you through a task app in 13 steps.

## 1. The contract

The Notes screen contract uses four types. Each implements a marker interface with no members.
If a screen sends no effects, you can use `UiEffect` directly. If it has no substates, you can
omit the substate type.

| Type | Marker | Purpose | Typical declaration |
|---|---|---|---|
| State | `UiState` | The data the screen displays | An immutable `data class` with default values |
| Intent | `UiIntent` | A user action or a request from the screen | A `sealed interface` with a `data object` or `data class` for each case |
| Effect | `UiEffect` | A one-off request from the ViewModel to the UI, such as moving focus | A `sealed interface` |
| Substate | `UiSubstate` | A dialog, bottom sheet, snackbar or notice the screen can show and dismiss | A `sealed interface` with one type per item |

```kotlin
data class NotesUiState(
    val notes: ResourceState<List<Note>> = noneResource(),
    val draft: String = "",
) : UiState

sealed interface NotesUiIntent : UiIntent {
    data object Initialization : NotesUiIntent
    data object Reload : NotesUiIntent
    data class UpdateDraft(val text: String) : NotesUiIntent
    @Description(value = "Add the draft to the list of notes")
    data object Add : NotesUiIntent
    data class ConfirmDelete(val note: Note) : NotesUiIntent
    data object OpenAbout : NotesUiIntent
}

sealed interface NotesUiEffect : UiEffect

sealed interface NotesUiSubstate : UiSubstate {
    data class ConfirmDelete(val note: Note) : NotesUiSubstate
}
```

Use `@Description` from `com.keltam.kore` to document intent classes, screen routes and their
properties in the Kore spec.

- **Compute derived values on demand.** If a value depends on other fields, give it a getter
  in your `UiState`. In the desktop demo, this keeps `visibleNotes` in sync with the notes and filter.
- **Give each gesture an intent.** Name it after what happened or what the user wants to do
  (`UpdateDraft`, `Add`). The screen sends the intent and the ViewModel decides how to handle it.
- **Use substates for content that stays open.** Kore delivers each effect once to a single collector.
  The handler processes effects one at a time in send order.
  A substate lets you replace or dismiss a dialog and keeps it visible across recompositions.
- **Track loading with `ResourceState`.** Its five states are `None`, `Loading`, `Success`, `Error`
  and `LoadMore`. On reload, `toLoadMoreOrLoading()` returns `LoadMore` when it can keep existing
  data on screen and `Loading` otherwise. Use `transform { }` to change the data while preserving
  the resource state.

## 2. The ViewModel

Extend `KoreViewModel<S, I, E>`, annotate the class with `@KoreModel` and define an `@Action`
for each intent. Kore generates the dispatch function in the ViewModel’s package and the Koin
registration in `com.keltam.kore.generated`.
The function name follows the pattern `dispatch<ViewModel>Intent`. Here, `dispatchNotesViewModelIntent`
uses a `when` expression to call the action that handles the incoming intent.

```kotlin
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val addNote: AddNoteUC,
    private val repository: NotesRepository,
) : KoreViewModel<NotesUiState, NotesUiIntent, NotesUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { NotesUiState() },
) {
    @Action(NotesUiIntent.Initialization::class, NotesUiIntent.Reload::class)
    suspend fun load() { … }

    @Action(NotesUiIntent.UpdateDraft::class)
    fun updateDraft(intent: NotesUiIntent.UpdateDraft) {
        setUiState { copy(draft = intent.text) }
    }

    @Action(NotesUiIntent.Add::class)
    suspend fun add() {
        val text = uiState.draft
        if (text.isBlank()) {
            return
        }
        if (addNote(text = text) is Output.Success) {
            setUiState { if (draft == text) copy(draft = "") else this }
            NotesUiIntent.Reload.exec()
        }
    }

    @Action(NotesUiIntent.ConfirmDelete::class)
    suspend fun confirmDelete(intent: NotesUiIntent.ConfirmDelete) { … }

    @Action(NotesUiIntent.OpenAbout::class, navigatesTo = [AboutRoute::class])
    fun openAbout(nav: Navigator) {
        nav.navigate(route = AboutRoute)
    }
}
```

- **Koin supplies constructor arguments.** The generated code calls `get()` for required dependencies,
  including `SavedStateHandle`, and `getOrNull()` for nullable ones. Use Kore’s `@Named(value = "x")`
  to select a qualifier. Kore skips parameters with defaults, so Kotlin uses the defaults and tests
  can pass other values. Inside `defaultUiState`, read navigation arguments from the `SavedStateHandle`
  receiver to build the initial state.
- **Declare each `@Action` as a public member function.** It may suspend. It can take the intent,
  a non-null `Navigator`, both in that order, or neither. It cannot be generic, take context
  parameters or be an extension. To handle several intents, list them in `@Action` and use a common
  supertype if the function takes an intent. An intermediate sealed type covers all its subtypes.
  Kore checks that every concrete intent reaches exactly one action and every action is reachable.
- **Read the current state with `uiState` and update it with `setUiState { copy(…) }`.** Kore may run
  the reducer more than once. Keep it pure and finish any suspending work before you call it.
- **Set `isLoading = true` to flag the screen as busy.** The UI reads `isLoading()` and decides
  how to display the loading indicator.
- **Call `effect.send()` to send an effect and `intent.exec()` to queue another intent.** For example,
  `NotesUiIntent.Reload.exec()` reloads the list after the app saves a note.
- **Open a substate with `value.enable()`.** Use `value.enable(duration = 2.seconds)` to dismiss it
  automatically. A plain `enable()` keeps the current value if the same type is already open.
  Use `value.enableOrReplace()` to replace it in place and `disableUiSubstate<T>()` to close it.
  If the substate depends only on UI state, register `deriveUiSubstate(kClass = T::class) { state -> … }`
  once in `init`. Kore applies it immediately and on state changes. Return a value to show the
  substate or `null` to close it.
- **Intents start in order and can run concurrently.** Kore launches a coroutine for each intent.
  It reports uncaught action errors to `UncaughtIntentErrors`. It skips a `CancellationException`
  only if the coroutine itself is already canceled. See [Usage in the README](../README.md#usage).

The desktop demo uses two more helpers from `kore`.

- **Notify other screens with `AppSignal`.** In the receiving ViewModel, call `onSignal(key = KEY) { … }`.
  Send a signal with `AppSignal.send(key = KEY)`, optionally passing `data`. Only active listeners
  receive it. When About resets the notes, the Notes ViewModel stays alive on the back stack and
  reloads the list.
- **Debounce a search with `singleJobHandler()`.** Keep one handler in the ViewModel with
  `private val applyFilter = singleJobHandler()`. Each `applyFilter { … }` call cancels the previous
  job and waits 350 ms before running the block. Set `debounce` to change the delay.

## 3. The screen

Declare a top-level `@Composable` function named `<X>Screen`, even for dialogs and bottom sheets.
Make it public or `internal`, with no overloads in the package, receiver or type parameters.
For each `@KoreScreen`, KSP looks in the same package for an `@KoreModel` class named `<X>ViewModel`.
Use `Stateful<XViewModel> { … }` inside the screen. The host creates the ViewModel for the back
stack entry after the guards allow navigation. The screen cannot take a `KoreViewModel` or any of its
subtypes as a parameter. Every parameter needs a default.
Neither `@KoreScreen` nor `@KoreShell` accepts context parameters.

`Stateful` reuses the entry’s ViewModel when both the `ViewModelStoreOwner` and the exact ViewModel
type match. Otherwise, it asks Koin for the requested type.

```kotlin
@KoreScreen(route = NotesRoute::class, deepLink = "notes")
@Composable
fun NotesScreen() = Stateful<NotesViewModel> {
    val state by uiState()
    val loading by isLoading()

    OnInit { execUiIntent(intent = NotesUiIntent.Initialization) }
    Button(onClick = { execUiIntent(intent = NotesUiIntent.OpenAbout) }) {
        Text(text = "About")
    }

    DialogUiSubstate<NotesUiSubstate.ConfirmDelete> { confirm ->
        ConfirmDeleteDialog(
            note = confirm.note,
            onConfirm = { execUiIntent(intent = NotesUiIntent.ConfirmDelete(note = confirm.note)) },
            onCancel = ::dismiss,
        )
    }

    NotesContent(state = state, loading = loading, onAdd = { execUiIntent(intent = NotesUiIntent.Add) })
}
```

- **Send the initialization intent in `OnInit { }`.** Once the block finishes, Kore skips it on later
  visits with the same ViewModel. If the screen leaves the composition before the block finishes,
  Kore retries on the next visit. The flag and UI state live in memory, so initialization runs
  again after process recreation.
- **Handle one-off effects in `OnUiEffect { }`.** Use it to request focus or open something outside
  the app. The handler processes effects in order, one at a time. Kore buffers up to 64 pending
  effects. If the buffer fills up, Kore drops incoming effects and reports the loss to `UncaughtIntentErrors`.
- **Choose how to show each substate.** `DialogUiSubstate`, `BottomSheetUiSubstate` and
  `FlexModalUiSubstate` show content while the substate is active. The flexible modal uses a dialog
  in wide windows and a bottom sheet in narrow ones. Call `dismiss()` to close it. To show content
  inline, use `UiSubstateIsEnabled<T> { }`. To queue snackbars, put `SnackbarHostUiSubstate` in the
  `snackbarHost` slot of a `Scaffold`. Your app supplies the theme and content.
- **Define global substates once** at the root with `GlobalUiSubstate(substates = { … }) { … }`.
  Each `Stateful` renders them for its own ViewModel. That ViewModel enables a global substate
  just like any other, for example with `ErrorNotice(message = message).enable()`.
- **Preview the screen without a ViewModel or Koin.** Use
  `ScreenPreview(uiState = uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen() }`.
  `Stateful` uses the supplied state and simulated intent handlers. The preview skips `OnInit` and
  sends no effects to `OnUiEffect`.

### Navigation

Declare serializable routes in `navigation/routes`, connect each route to its composable with
`@KoreScreen` and place `KoreNavHost` at the app root. The host manages the back stack and supplies
each destination’s ViewModel. Annotate `AboutViewModel` with `@KoreModel` just like `NotesViewModel`.

When the user taps About, the screen sends `NotesUiIntent.OpenAbout`. The action lists `AboutRoute`
in `navigatesTo` and calls `nav.navigate(route = AboutRoute)` to open it.

In a deep link pattern, use a `{field}` placeholder for each required route argument. Optional
arguments can go in the query string. If several patterns match, Kore compares segments from left
to right. At the first segment where one pattern has a literal and another has a placeholder,
the literal wins. `KoreDestinationRegistry.urlFor`
returns a URL only if it resolves to the same route with the same arguments. Otherwise it returns `null`.

```kotlin
@Serializable
@Description(value = "View and edit notes")
data object NotesRoute

@Serializable
@Description(value = "Show information about the app")
data object AboutRoute

@KoreScreen(route = AboutRoute::class, deepLink = "notes/about")
@Composable
fun AboutScreen() = Stateful<AboutViewModel> {
    Text(text = "About Notes")
}

@Composable
fun App() {
    KoreNavHost(start = NotesRoute)
}
```

Use a graph to share a shell, transitions, hosts and guards across destinations. See the
[navigation guide](https://docs.keltam.com/kore/guides/navigation/) for host setup and
[advanced navigation](https://docs.keltam.com/kore/guides/advanced-navigation/) for graph configuration.

### Deep links and development tools

For each `@KoreScreen` with `kind = DestinationKind.Screen`, set `deepLink` to a pattern or
`KoreScreen.NO_LINK`. Use each required field’s serial name in the path, as in `notes/{id}`.
Fields without defaults are required, as are fields marked `@Required` even if they have defaults.
Optional fields you leave out of the path can go in the query string.

From a coroutine in your app, call `KoreNavigation.open(url = url)` to validate the arguments
and run the destination’s guards. When the platform supplies a URL, queue it for the main host
with `KoreDeepLinks.open(url = url)`. On the web, the main host reads the startup URL.
The [deep links guide](../site/src/content/docs/guides/deep-links.md) covers entry points for all
four platforms and the settings in `kore.json`.

Run `kore docs` to generate documentation from the Kore spec. Use `kore docs --check` to compare
the generated output with the files on disk without changing them.

The Notes example sends intents as Kotlin objects. To dispatch them by type and JSON, apply
`org.jetbrains.kotlin.plugin.serialization` and add `kotlinx-serialization-json` to the module.
Annotate the sealed intent interface and each concrete variant with `@Serializable`. Make sure
their fields are serializable too, including `note` in `ConfirmDelete`.

The [driver](../site/src/content/docs/guides/driver.md) lets you inspect and control the app from
within its own process. The [development MCP server](../site/src/content/docs/guides/mcp.md)
exposes the spec and can connect to a debuggable app. The
[embedded agent](../site/src/content/docs/guides/agent.md) checks permissions before calling driver tools.

## 4. Koin registration

Apply the `com.keltam.kore` Gradle plugin to each module that provides ViewModels, use cases,
repositories, data sources or layerless definitions. The plugin configures the symbol processor.
In the app module, add `kore { app() }`.

The plugin writes both `startKore` overloads to `KoreStart.kt`. On Multiplatform and Android,
you can import `startKore` after Gradle sync. On the JVM, the IDE needs to run `prepareKotlinIdeaImport`.
If it skips that task, run `generateKoreStart`. KSP generates `koreModules` during compilation,
so the IDE may resolve `startKore` but flag `koreModules` in `KoreStart.kt` until the first build.

Call `startKore()` to load just the generated modules. In Java, use `KoreStartKt.startKore()`.
Use the same call in Swift when you import a Kotlin/Native framework through the Objective-C bridge.

```kotlin
fun main() {
    startKore()
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

Use `startKore { … }` to configure Koin’s logger, `allowOverride`, `androidContext` and properties.
Koin applies these settings and loads any modules in the block before it loads `koreModules`.
If both register the same key, Kore’s definition wins by default. With `allowOverride(false)`,
the conflict causes startup to fail.

To override a Kore definition, call `loadKoinModules(…)` after `startKore()` with overrides enabled.
If you manage startup yourself with `startKoin`, load the replacement last.

### Android

Call `startKore()` in `Application.onCreate`. To pass the Android context, add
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

If your Android launcher is a separate module with `kore { androidHost("com.example.notes") }`,
import `startKore` from the launcher’s `namespace`. It delegates startup to the shared app.
With `kore.mcp=true`, it also starts the bridge in debuggable variants outside the `release` build
type. See the [MCP guide](../site/src/content/docs/guides/mcp.md).

### Multi-module projects

1. Apply `id("com.keltam.kore")` to each feature module, each shared module with registrations
   and the app. Declare Gradle dependencies as usual. Kore uses the Gradle path as the module ID.
2. Mark the app with `kore { app() }`. Kore recognizes `:apps:<name>` as an app and also infers
   the app role from `application` or `com.android.application` when the module has no assigned layer.
3. For HTTP remote data sources, configure a client in the networking module. See [HTTP clients](#6-http-clients).
4. Import `startKore` from the generated package and call `startKore()`. Kore looks for a package
   name in `kore { packageName.set("com.example.notes") }`, the Android `namespace` and the Gradle
   `group`, in that order.

Each generated Koin module includes the modules the processor discovers on its compile classpath.
For example, if two features depend on the networking module through `implementation`, both include
it. When the app loads both features, Koin loads the networking module only once.

The [desktop demo](../samples/desktop/README.md) uses `serverModule` to register an in-memory mock HTTP engine.

To exclude a feature, pass its Gradle path to `kore { exclude(":feature:x") }`. The processor checks
the module IDs in the metadata it can see on the compile classpath, including indirect dependencies.
Compilation fails if any of the remaining modules includes the excluded feature. Exclude that
module too or rebuild it without the feature. Exclusions affect Koin registration and HTTP client validation
in the app. They leave Gradle dependencies on the classpath.

## 5. Layers

Put business rules and operations that coordinate several steps in a use case. For a
straightforward read or write, the ViewModel can call the repository interface directly.
In this simplified example, `NotesViewModel` uses `AddNoteUC` to add notes and `NotesRepository`
to read and delete them. The snippets below show the code for adding a note.

Kore checks declarations, naming conventions and dependencies between projects with assigned
layers. Keep the theme and shared components in [`design`](#design-system).

### Domain

Annotate a domain operation with `@UseCase`. Kore registers it in Koin with `factory { }`, so each
request gets a separate instance. Here `AddNoteUC` trims the text and passes it to the repository.
Of the two type arguments in `Output`, only `AddNoteResult` can share a package with `AddNoteUC`.
Declare `NotesError` in a separate package, such as `domain.error`.

```kotlin
import com.keltam.kore.output.Output
import com.keltam.kore.output.map

@UseCase
class AddNoteUC(private val repository: NotesRepository) {
    suspend operator fun invoke(text: String): Output<AddNoteResult, NotesError> =
        repository.add(text = text.trim()).map { AddNoteResult(note = it) }
}

data class AddNoteResult(val note: Note)
```

- **Name the class `<Base>UC`**, for example `AddNoteUC`. Declare exactly one public `operator fun invoke`.
  It may suspend. Keep other functions and properties private unless they override a member.
  You can declare nested types.
- **Use the same base name for types specific to `invoke`.** At most one parameter can have a type
  declared in the use case’s package. Name that type `<Base>Params`. Kore checks only the parameter’s
  outer type. For the return type, Kore also checks type arguments inside `Output`, `Result`, `Flow`
  and other generic types. Any type from the same package must be named `<Base>Result`. Both checks
  ignore types nested in the use case and types from other packages.

### Data

Annotate the data layer implementation with `@Repository`. A class named `<Base>RepositoryImpl`
must directly implement exactly one interface named `<Base>Repository`. It can implement other
interfaces, and the repository interface can live in another Gradle module.

Kore registers a factory under the domain interface. If at least one function uses a queue, Kore
wraps the implementation as shown below. Otherwise, the factory returns the implementation directly.
See the [queue rules](processor.md#repository-queues).

```kotlin
factory<NotesRepository> { NotesRepositoryQueued(NotesRepositoryImpl(remote = get()), get()) }
```

```kotlin
// Domain layer
enum class NotesError { Unavailable }
interface NotesRepository {
    suspend fun add(text: String): Output<Note, NotesError>
}

// Data layer
@Repository
class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun add(text: String): Output<Note, NotesError> =
        remote.add(note = NewNoteDto(text = text)).mapFailure { NotesError.Unavailable }
}
```

Mark each data source with a single annotation, such as `@RemoteDS` for a remote source or
`@LocalDS` for a local one. End its name with the annotation name, as in `NotesRemoteDS`.
With `kore { networking() }`, you can define an HTTP contract directly in an interface.

```kotlin
@RemoteDS(client = "notes")
interface NotesRemoteDS {
    @Post(path = "notes")
    suspend fun add(
        @Body
        note: NewNoteDto,
    ): NetworkOutput<Note>
}

@Serializable
data class NewNoteDto(val text: String)

@Serializable
data class NoteDto(val id: Int, val text: String)

@DtoMapper
fun NoteDto.toNote(): Note = Note(id = id, text = text)
```

Kore generates the `NotesRemoteDS` implementation and registers a factory for the interface in Koin.
The generated code sends `NewNoteDto` in the request body and calls `NoteDto.toNote()` to map the
response to a domain model. The repository uses `mapFailure` from `com.keltam.kore.output` to
convert `NetworkError` to `NotesError` while preserving successful results.

With `@RemoteDS(client = "notes")`, make sure the app loads a module that declares
`@HttpClientInstance(name = "notes")`. If you omit `client`, Kore looks for an unnamed
`@HttpClientInstance`. See the [HTTP remote data source rules](processor.md#http-remote-data-sources).

For a WebSocket connection or an SDK, write an `@RemoteDS` class and pass its dependencies through
the constructor. Kore registers a factory for the class in Koin.

To define your own kind of data source, mark an annotation whose name ends in `DS` with `@DataSource`.
For example, declare `@DataSource annotation class MemoryDS` and annotate `AppMemoryDS` with
`@MemoryDS`, as in [`fixtures/`](../fixtures/README.md). The annotation can live in another Gradle module.

Use concrete classes for use cases, repository implementations and class-based data sources.
Both the class and its primary constructor must be public or `internal`. The class cannot be `inner`
or have type parameters.

By default, Kore queues calls to `suspend` functions in the repository contract. Non-suspending
functions and functions that return `Flow` or a subtype run directly. The default queue key
includes the fully qualified interface name, function name, parameter types and generic parameter bounds.

Configure queues on the `@Repository` implementation. Use `@QueueKey` on parameters and `@SharedQueue`
on functions only when the function uses a queue. Add `@Concurrent` to an override to bypass its queue
or to the class to bypass all queues. The processor rejects `@Concurrent` on a function that already
runs directly because of its signature or the class annotation.
See [Coordination](../site/src/content/docs/guides/coordination.mdx) and
[Output](../site/src/content/docs/guides/result.mdx).

### Layerless definitions

- **`@Single`** creates an instance on the first request and shares it across subsequent requests.
  Use it for a cache or session.
- **`@Factory`** creates a separate instance for each request.
- **`@Named(value = "x")`** selects the registration with qualifier `"x"` for a parameter.
  Use `@Single(name = "x")` or `@Factory(name = "x")` to distinguish registrations of the same type.
  An empty string means no qualifier. Kore rejects names that contain only whitespace, both at
  registration and at injection.

Apply `@Single` or `@Factory` to a class that follows the constructor rules above or to a public
or `internal` top-level function. On a class, use `binds` to register the same definition under
its supertypes too.

A provider function must have a unique name in its package. It cannot be an extension, be generic,
take context parameters or suspend. Kore registers the function’s return type, which Kotlin can
infer. The type must be non-null and cannot be `Unit` or `Nothing`. Use one registration annotation
per declaration. All these annotations come from `com.keltam.kore`.

### Design system

Keep the theme and shared components in `:core:design`. If you use another path, include the project
in `settings.gradle.kts`, apply the Kore plugin and declare `kore { design() }` or
`kore { layer(KoreLayer.Design) }` in the module.

Kore discovers `design` modules when Gradle evaluates their projects. If configuration on demand
can skip yours, add `kore.designModules=:brand:theme` to the root `gradle.properties`. Separate
multiple paths with commas. Kore assigns the `design` layer to each listed module unless its
build script explicitly sets another layer.

Modules in `ui`, `app` and `navigation` can depend on `design`. Modules in `domain`, `data`, `fixture`
and `core` cannot. A `design` module can depend on `core`, other `design` modules and projects with
no assigned layer, such as a BOM.

- **Theme.** Define colors, typography, shapes and opacity values in `design`. Create a
  `<Prefix>Theme(dark = …) { }` composable and an object with the same name. Screens read
  `.colors`, `.typography`, `.shapes` and `.isDark` from this object. Map the roles to Material’s
  `ColorScheme`, `Typography` and `Shapes` in the composable so Material components inherit the theme.
  Mark the composable with `@KoreTheme` from `com.keltam.kore`. Use a public top-level function
  with a unique name in its package and no receiver, type parameters or context parameters.
  End the parameter list with `content: @Composable () -> Unit` and give all other parameters defaults.

  `kore init` wraps the app in `MaterialTheme`. Replace it in `App.kt` with your theme.
  `kore new screen` looks for a single `@KoreTheme` in the project’s `commonMain` sources and uses
  it in generated previews.
- **Colors.** Name colors by role. Use `background` and `surface` for backgrounds, `textPrimary`
  and `textSecondary` for text, and `outline` and `divider` for borders. Use `brand` for fills,
  `accent` for text, icons and controls, and `accentContainer` for a subtle background.
  For each status (`success`, `warning`, `danger`, `info`), define `<status>` for the fill,
  `<status>Text` for text with at least 4.5:1 contrast, `<status>Container` for a subtle background
  and `on<Status>` for content on the fill. Use the matching `on…` role whenever you place content on a fill.
- **Typography, shapes and opacity.** Name the typography roles for Material and your product.
  Adjust the font weight of each role as needed. Give each component type a named corner radius
  and use named opacity values such as `Alpha.Disabled` and `Alpha.Hover`.
- **Components.** Group the colors for all component states in an `@Immutable` `data class <Component>Colors`.
  In `object <Component>Defaults`, define `fun colors(…): <Component>Colors` to read the theme.
  Use its result as the default for the component’s `colors` parameter. Expose variants through
  parameters such as `style`, `tone` or `selected`.
- **Exceptions.** Maps, barcodes, drawings, user-selected colors and monospaced receipts may need
  their own values. Give the element a name and apply `@OutsideTheme(reason = "…")` to the smallest
  scope that needs the exception. Explain why the theme does not apply.

In this abbreviated example, `DemoTokens` groups the brand roles and `demoTokens(dark = dark)`
selects the light or dark palette. `DemoTheme` passes those roles to Material.

```kotlin
private val LocalDemoTokens = staticCompositionLocalOf<DemoTokens> {
    error(message = "Missing DemoTheme at the root")
}

object DemoTheme {
    val colors @Composable get() = LocalDemoTokens.current.colors
    val typography @Composable get() = LocalDemoTokens.current.typography
    val shapes @Composable get() = LocalDemoTokens.current.shapes
    val isDark @Composable get() = LocalDemoTokens.current.isDark
}

@KoreTheme
@Composable
fun DemoTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val tokens = demoTokens(dark = dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand, onPrimary = colors.onBrand,
        background = colors.background, onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(value = LocalDemoTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(bodyMedium = tokens.typography.bodyMedium),
            shapes = Shapes(small = tokens.shapes.button),
            content = content,
        )
    }
}
```

```kotlin
enum class NoticeTone { Info, Warning }

@Immutable
data class NoticeColors(val text: Color, val container: Color)

object NoticeDefaults {
    @Composable
    fun colors(tone: NoticeTone): NoticeColors = with(receiver = DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(text = infoText, container = infoContainer)
            NoticeTone.Warning -> NoticeColors(text = warningText, container = warningContainer)
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone = tone),
) {
    Surface(color = colors.container) {
        Text(text = message, color = colors.text, style = DemoTheme.typography.bodyMedium)
    }
}

@OutsideTheme(reason = "The barcode reader requires black modules on a white background.")
private val barcodeInk = Color.Black
```

#### What Kore checks

When the build includes a `design` module, Kore checks the sources KSP processes. On Multiplatform,
it checks only `commonMain` and skips platform-specific source sets such as `androidMain` and
`desktopMain`. In `ui` and `app`, each diagnostic points to the file and line where you should
use the theme.

| When Kore finds… | Use… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` or `shapes`, even with aliases, parentheses around the receiver or inside `with(MaterialTheme) { … }` | The corresponding role in `<Prefix>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` with numeric channels or Compose colors such as `Color.White` | A `<Prefix>Theme.colors` role. Kore allows `Color.Transparent` and `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefix>Theme.isDark`. |
| `fontSize`, `lineHeight`, `fontFamily` or `letterSpacing` arguments in Compose calls Kore recognizes, such as `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` or `copy` on a text style or typography role | A `<Prefix>Theme.typography` role. |
| `RoundedCornerShape` or `CutCornerShape` with dimensions outside the theme | A shape from `<Prefix>Theme.shapes`. Kore allows `CircleShape` and shapes you build entirely from `<Prefix>Theme.shapes` values. |
| `copy(alpha = …)` with a numeric literal on a `Color` or theme color role | A named opacity value in `Alpha`. |

In `ui` and `app`, Kore skips comments, string text, generated sources under the build directory,
preview functions and classes that implement `PreviewParameterProvider` directly or indirectly.
It checks code inside `${…}` interpolations. Kore uses KSP symbols to identify annotations and
expand type aliases.

Apply `@OutsideTheme` to a class, function or property. To cover a file, use
`@file:OutsideTheme(reason = "reason")`. Supply a nonblank reason.

KSP cannot tell Kore which declaration every expression refers to. Kore uses visible imports,
scopes and receivers to identify calls. If a call appears to break a rule but Kore cannot identify
it with certainty, Kore issues a warning even in `Strict` mode. The analysis covers only some cases
of implicit receivers and Kotlin type inference.

Adding or removing a declaration in one file can change how a name resolves in another.
While these checks run, the plugin disables incremental KSP in the modules it checks so Kore
can inspect every source file in the compilation.

In `design`, if a module declares both a public composable `<X>` and a `data class <X>Colors`,
annotate the class with `@Immutable`. In the same scope as the class, declare `object <X>Defaults`
with a `colors(…)` function that returns a non-null `<X>Colors`. Among public composables, only
`<X>` can accept those colors. The rule matches names. For example, `DemoTheme` can take the
overall `DemoColors` palette if the module has no public `Demo` composable.
Check role selection, contrast and theme placement during visual review.

The processor checks the `@KoreTheme` signature independently of `designCheck` and allows only
one `@KoreTheme` declaration per module.

To configure design checks, import `com.keltam.kore.gradle.KoreModuleCheck` in your Gradle script.
The default, `kore { designCheck = KoreModuleCheck.Strict }`, fails the build on violations.
`KoreModuleCheck.Warn` reports warnings and `KoreModuleCheck.Off` skips these checks in the project.
Builds without a `design` module skip these rules.

If the build includes `design` and an Android launcher uses `androidHost(…)` without KSP, `Strict`
fails the build, `Warn` warns and continues, and `Off` skips the check.

## 6. HTTP clients

Enable `kore { networking() }` in the networking module and each module that declares an `@RemoteDS`
interface. Add a Ktor engine for each platform. This JVM example uses `io.ktor:ktor-client-cio`,
`ktor-client-content-negotiation` and `ktor-serialization-kotlinx-json`. Use the same Ktor version for all three.

```kotlin
import com.keltam.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

@HttpClientInstance(name = "notes")
internal fun notesClient(): HttpClient = HttpClient(engineFactory = CIO) {
    expectSuccess = true
    defaultRequest { url(urlString = "https://notes.example/") }
    install(plugin = ContentNegotiation) { json() }
}
```

Put `@HttpClientInstance` on a public or `internal` top-level function that returns `HttpClient`.
Give it a unique name in its package. It cannot be an extension, be generic, take context parameters
or suspend. The trailing slash in the base URL lets the client resolve relative paths such as `notes`.

The client and interface can live in different modules. When you compile the app, Kore checks
that every requested client has a registration and that no two registrations share a name.
Koin shares one instance per name and one for the unnamed client. Closing Koin closes the clients
you registered with `@HttpClientInstance`.

In tests, register the client returned by `fakeHttpClient` with the qualifier the interface requests.
It simulates the server and configures JSON conversion, so you can check the request and the
resulting `NetworkOutput` without opening a connection. Close the test client when you finish.

## 7. Tests

Keep the test in the same Gradle module as the ViewModel so it can call the `internal` dispatch
function Kore generates. Add `@file:OptIn(KoreInternalApi::class)` at the top of the test file
to use `bindKoreIntents`.

Inside `runKoreTest { }`, create the ViewModel, bind the dispatch function and send an intent.
Call `awaitIdle(owner = viewModel)` to wait for pending intents and their child coroutines to
finish before you check the state.

```kotlin
@Test
fun givenDraft_whenEdited_thenUpdatesState() = runKoreTest {
    val repository = mock<NotesRepository>()
    val viewModel = NotesViewModel(
        savedStateHandle = SavedStateHandle(),
        addNote = AddNoteUC(repository = repository),
        repository = repository,
    )
    viewModel.bindKoreIntents { intent ->
        dispatchNotesViewModelIntent(
            viewModel = viewModel,
            intent = intent,
        )
    }

    viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = "Call Anna"))
    awaitIdle(owner = viewModel)

    assertEquals(
        expected = "Call Anna",
        actual = viewModel.uiState.draft,
    )
}
```

See [Unit, UI and integration tests](testing.md) for setup and examples covering effects, substates and errors.

The desktop demo includes three test suites. Together they exercise the app with Compose, Koin
and a mock HTTP engine.

- [`AppTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppTest.kt)
  checks startup, note management through the driver and navigation between screens.
- [`AppChatTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppChatTest.kt)
  covers chat interactions, approval and rejection of changes, and loading errors.
- [`AppSpecTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppSpecTest.kt)
  validates Kore spec schemas and checks that serialized intents update the text field.
