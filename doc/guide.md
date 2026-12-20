# Using Kore

[Español](guide.es.md)

Build a screen from its MVI contract through the ViewModel, Compose UI, Koin registration,
application layers and HTTP remote data sources. See [Usage in the README](../README.md#usage)
for Gradle setup, [Unit, UI and integration tests](testing.md) for testing and
[The processor](processor.md) for the rules Kore checks at compile time.

The [interactive Kore tutorial](https://docs.keltam.com/kore/tutorial/) builds a task app in 13 steps.

## 1. The contract

Each screen declares four types. Kore recognizes them by marker interfaces with no members.

| Type | Marker | Purpose | Declaration |
|---|---|---|---|
| State | `UiState` | Everything the screen renders | An immutable `data class` with default values |
| Intent | `UiIntent` | What the user does or the screen requests | A `sealed interface` with a `data object` or `data class` per case |
| Effect | `UiEffect` | A one-off signal from the ViewModel to the UI, such as a focus request | A `sealed interface` |
| Substate | `UiSubstate` | A dialog, bottom sheet, snackbar or notice that opens and closes over the screen | A `sealed interface` with one type per item |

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

Use `com.keltam.kore.Description` on each intent class, each screen route and the properties you want to document.

- **Compute derived state on demand.** If a value depends on other fields, make it a computed `UiState`
  property. This keeps a filtered list such as `visibleNotes` in the demo up to date.
- **Give each gesture an intent.** Name it after what happened or what the user requests (`UpdateDraft`, `Add`).
  The screen sends the intent. The ViewModel decides how to handle it.
- **Use substates for content you can open and replace.** Kore delivers effects once, in order.
  A dialog that you can close, replace or restore after recomposition belongs in a substate.
- **Use `ResourceState` for resources you load.** Its states are `None`, `Loading`, `Success`, `Error`
  and `LoadMore`. The last keeps earlier data visible while refreshing. `toLoadMoreOrLoading()` chooses
  between `LoadMore` and `Loading` on reload. `transform { }` changes the data and preserves the loading state.

## 2. The ViewModel

A Kore ViewModel extends `KoreViewModel<S, I, E>`, carries `@KoreModel` and handles each intent with an
`@Action` function. Kore generates intent dispatch (`dispatch<ViewModel>Intent`, a `when` over the intent)
and the Koin registration.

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

- **Koin supplies constructor arguments.** It calls `get()` for each parameter, including `SavedStateHandle`.
  Kore’s `@Named(value = "x")` requests that qualifier. Nullable parameters use `getOrNull()`. Parameters with
  defaults keep those values, which lets tests supply alternatives. `defaultUiState` uses `SavedStateHandle`
  as its receiver to build the initial state from navigation arguments.
- **An `@Action` is public and may suspend.** It takes the intent or no argument, with an optional
  `Navigator` at the end. It accepts no context parameters. An action can handle several intents. Its intent
  parameter, if present, must then be a common supertype. An intermediate sealed type covers all its subtypes.
  Compilation fails unless each intent has exactly one action.
- **`setUiState { copy(…) }` updates state.** The reducer can run more than once. Keep it pure and perform
  any suspending work beforehand. Read the current state with `uiState`.
- **`isLoading = true`** turns on the screen’s global loading indicator. The UI reads it with `isLoading()`.
- **`Effect.send()`** sends an effect. **`Intent.exec()`** queues another intent from the ViewModel.
  The example uses it to reload after adding a note.
- **Open a substate** with `value.enable()` or `enable(duration = 2.seconds)` for automatic dismissal.
  Replace it in place with `enableOrReplace()` and close it with `disableUiSubstate<T>()`.
  For a substate that simply reflects state, declare `deriveUiSubstate(T::class) { state -> … }` once in `init`.
  The substate stays open while the function returns a value.
- **Intents start in order and can run concurrently.** Kore launches one coroutine per intent.
  Errors that escape an `@Action` go to `UncaughtIntentErrors`. See [Usage in the README](../README.md#usage).

The `kore` module also provides two helpers.

- **`AppSignal`** lets independent screens communicate. Call `AppSignal.send(KEY)`, optionally with data,
  and listen with `onSignal(KEY) { … }` in the receiving ViewModel. Only current listeners receive the
  broadcast. In the example, the About screen resets the notes. The Notes screen stays alive behind it and reloads.
- **`singleJobHandler()`** debounces work that each new call replaces, such as search as you type.
  `applyFilter { … }` cancels the previous call and runs the latest one after 350 ms. Set `debounce` to change the delay.

## 3. The screen

For each `@KoreScreen`, KSP looks for an `@KoreModel` class named `<X>ViewModel` in the same package.
Name the function `<X>Screen`, even for dialogs and sheets. Use `Stateful<XViewModel> { … }` without
passing the ViewModel. The host creates the entry’s instance after the guards run. Other parameters need
defaults. Composables with `@KoreScreen` or `@KoreShell` accept no context parameters.

The screen’s `Stateful` uses the entry’s ViewModel when the `ViewModelStoreOwner` and requested type match.
Other `Stateful` calls request their own ViewModel from Koin.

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

- **`OnInit { }`** runs once per ViewModel. Send the initialization intent here. The flag lives in memory
  like the state, so initialization runs again when the system recreates the process.
- **`OnUiEffect { }`** receives effects one at a time, in order. Use it to request focus or open something
  outside the app.
- **Each substate has a component.** `DialogUiSubstate`, `BottomSheetUiSubstate` and `FlexModalUiSubstate`
  show their content while the substate is enabled. The flexible modal uses a dialog in wide windows and
  a bottom sheet in narrow ones. Call `dismiss()` to close it. Place `SnackbarHostUiSubstate` in the
  `snackbarHost` of a `Scaffold` to queue snackbars. `UiSubstateIsEnabled<T> { }` renders inline content
  while the substate is open. Your app supplies the theme and visual content.
- **Declare global substates** once at the root with `GlobalUiSubstate(substates = { … }) { … }`.
  Each ViewModel enables them on itself like any other substate (`ErrorNotice(message = message).enable()`).
  Each `Stateful` renders them with its own ViewModel.
- **Previews** render a screen without a ViewModel or Koin. Use
  `ScreenPreview(uiState = uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen() }`.
  In a preview, `Stateful` uses the supplied state and simulated handlers and skips Koin lookups.

### Navigation

Declare serializable routes in `navigation/routes`. Connect each composable with `@KoreScreen` and mount
the host at the app root. The About button sends `NotesUiIntent.OpenAbout`. The action uses the `Navigator`
to open `AboutRoute` and declares it in `navigatesTo`. The host maintains the back stack and provides each
destination’s ViewModel. Annotate `AboutViewModel` with `@KoreModel` just like the Notes ViewModel.

For a link to a screen, include each route argument without a default in the path as `{field}`.
Arguments with defaults can go in the query. When several patterns match, a literal wins at the first
segment where one pattern uses a literal and another uses a placeholder. `urlFor` publishes a link
when it resolves to the same route with the same arguments.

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

Graphs share a shell, transitions, hosts and guards. See the
[navigation guide](https://docs.keltam.com/kore/guides/navigation/) to mount the host and
[advanced navigation](https://docs.keltam.com/kore/guides/advanced-navigation/) to configure the graph.

### Deep links and development tools

Each `@KoreScreen` of kind `Screen` declares a `deepLink` pattern or `KoreScreen.NO_LINK`.
Use the serial name of each route argument without a default in the path, as in `notes/{id}`.
Arguments with defaults that you omit from the path can go in the query.
In the app, `KoreNavigation.open(url)` validates the route and runs its guards.
Use `KoreDeepLinks.open(url)` to pass in a platform URL. On the web, the main host reads the startup URL.
The [deep links guide](../site/src/content/docs/guides/deep-links.md) covers all four platform entry points
and configuration in `kore.json`.

`kore docs` generates documentation from the spec. `kore docs --check` verifies the output.
Use the [driver](../site/src/content/docs/guides/driver.md) to inspect or operate the app in process.
The [development MCP server](../site/src/content/docs/guides/mcp.md) exposes the spec and can connect to
a debuggable app. The [embedded agent](../site/src/content/docs/guides/agent.md) uses driver tools
under a permission policy.

## 4. Koin registration

The Kore plugin configures the processor. Apply `com.keltam.kore` to modules that provide ViewModels,
use cases, repositories, data sources or layerless definitions. In the app, use `kore { app() }`.
The plugin writes both `startKore` overloads in `KoreStart.kt`. KSP generates `koreModules` at compile time.
On Multiplatform and Android, you can import `startKore` after sync. On the JVM, this depends on whether
the IDE runs `prepareKotlinIdeaImport`. Run `generateKoreStart` if the IDE skips that task.
Before the first build, the IDE may flag `koreModules` in `KoreStart.kt` and still resolve your call.

In Java, or in Swift when you import a Kotlin/Native framework through the Objective-C bridge, use
`KoreStartKt.startKore()`. Call the zero-argument overload if you only need the generated modules.

```kotlin
fun main() {
    startKore()
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

`startKore { … }` applies Koin settings (logger, `allowOverride`, `androidContext` and properties)
before loading `koreModules`. It also loads extra modules in the block first. If an extra module and Kore
register the same key, Kore’s definition wins by default. With `allowOverride(false)`, startup fails.
To override a Kore definition, call `loadKoinModules(…)` after `startKore()` or start Koin manually
with `startKoin` and load the replacement last.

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

If you have a separate Android launcher with `kore { androidHost("com.example.notes") }`, import
`startKore` from the launcher’s `namespace`. This entry point delegates to the shared app and starts
the bridge in enabled debuggable variants. See the [MCP guide](../site/src/content/docs/guides/mcp.md).

### Multi-module projects

1. Apply `id("com.keltam.kore")` to each feature module, shared modules with registrations and the app.
   Declare Gradle dependencies as usual. The plugin uses the Gradle path as the module ID.
2. Mark the app with `kore { app() }`. Kore also infers it from `application` or `com.android.application`.
3. For HTTP remote data sources, configure a client in the networking module. See [HTTP clients](#6-http-clients).
4. Import `startKore` from the generated package and call `startKore()`. Kore takes the package from
   `kore { packageName.set("com.example.notes") }`, the Android `namespace` or the Gradle `group`, in that order.

Each Koin module includes the registrations the processor discovers on its compile classpath.
If two feature modules depend on networking through `implementation`, both include the networking module
and the app loads it with them. Koin loads the same module only once even if it arrives through both paths.

The [desktop demo](../samples/desktop/README.md) registers an in-memory mock HTTP engine with `serverModule`.

To skip a feature, use its Gradle path in `kore { exclude(":feature:x") }`. The processor checks that the
ID appears in a visible hint or its inclusions. If another hint you plan to load already includes that
module, also exclude the hint or recompile the module that publishes it without that inclusion.
The exclusion applies to Koin registration and HTTP client validation in the app.
Gradle dependencies stay on the classpath.

## 5. Layers

The ViewModel requests a use case when an operation has rules or coordinates several steps.
For a direct read or write, it can request the repository interface. In this simplified example,
`NotesViewModel` uses `AddNoteUC` to add notes and `NotesRepository` to read and delete them.
Kore checks declarations, names and dependencies between projects with a layer.
The theme and shared components belong in [`design`](#design-system).

### Domain

`@UseCase` marks a domain operation. Kore registers it as a `factory { }` with a new instance per request.
Here it trims the text and asks the repository to add the note.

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

- **Name the class `<Base>UC`**, with a base such as `AddNote`. Declare one public `operator fun invoke`.
  It may suspend. Keep other declared functions and properties private unless they override a member.
  You can declare nested types.
- **Name types specific to `invoke` after the base.** At most one parameter can have a class from the same
  package as its type. Name that class `<Base>Params`. For return types, even inside types such as `Result`
  or `Flow`, name classes from the same package `<Base>Result`. Kore skips types nested in the use case and
  types from other packages. For parameters, Kore checks the parameter type without inspecting its type arguments.

### Data

`@Repository` marks the data layer implementation. `<Base>RepositoryImpl` directly implements exactly one
interface named `<Base>Repository`. It may implement other interfaces. The repository interface may live in
another Gradle module. Kore registers the queue wrapper under the domain interface.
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

`@RemoteDS` and `@LocalDS` mark remote and local data sources. Each source carries one such annotation
and its name ends with the annotation name. With `networking()`, you can declare the HTTP contract
directly in an interface.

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

The repository uses `mapFailure` from `com.keltam.kore.output` to convert `NetworkError` to `NotesError`
and preserve the data on success. Kore generates the implementation and registers a factory for the interface.
With `@RemoteDS(client = "notes")`, the app loads a module that declares `@HttpClientInstance(name = "notes")`.
If you omit `client`, the interface requests the unnamed `@HttpClientInstance`.
See the [HTTP remote data source rules](processor.md#http-remote-data-sources).

For a WebSocket connection or an SDK, implement an `@RemoteDS` class with constructor dependencies.
Kore registers a factory for the class in Koin.

For a custom data source type, declare an annotation with `@DataSource` and a name ending in `DS`.
For example, declare `@DataSource annotation class MemoryDS` and mark `AppMemoryDS` with `@MemoryDS`,
as in [`fixtures/`](../fixtures/README.md). The annotation can live in another Gradle module.

Use concrete, public or `internal` classes for use cases, repositories and data sources.
They cannot be `inner` or have type parameters. Their primary constructors must also be public or `internal`.

By default, `suspend` functions in the repository contract go through the queue wrapper.
Non-suspending functions and functions that return `Flow` or a subtype run directly.
The default key includes the fully qualified interface name, function name, parameter types
and generic parameter bounds. Only queued functions accept `@QueueKey` and `@SharedQueue`.
`@Concurrent` lets an eligible function run directly. On a class, it applies to all functions.
The processor reports an error if you add `@Concurrent` to a function that already runs directly
because of its signature or a class annotation.
See [Coordination](../site/src/content/docs/guides/coordination.mdx) and
[Output](../site/src/content/docs/guides/result.mdx).

### Layerless definitions

- **`@Single`** shares one instance and creates it on the first request. Use it for a cache or session.
- **`@Factory`** creates an instance per request. Use it for layerless objects that need separate instances.
- **`@Named(value = "x")`** on a parameter requests the registration with qualifier `"x"`. Declare it with
  `@Single(name = "x")` or `@Factory(name = "x")`. The name distinguishes registrations of the same type.
  An empty or blank name leaves both registration and injection unqualified.

Apply `@Single` or `@Factory` to a class with the same constructor rules or to a public or `internal` top-level
function. The function cannot have overloads in its package, an extension receiver, type parameters,
context parameters or the `suspend` modifier. Kore registers the function by its resolved return type.
Kotlin can infer that type. It must be non-null and cannot be `Unit` or `Nothing`.
On a class, `binds` also lets you request the definition by its supertypes.
Use one registration annotation per declaration. All these annotations come from `com.keltam.kore`.

### Design system

Keep the theme and shared components in `:core:design`. If you use another path, include the project
in `settings.gradle.kts`, apply the Kore plugin and declare `kore { design() }` or
`kore { layer(KoreLayer.Design) }` in the module.
Kore discovers `design` modules during project evaluation. If configuration on demand can skip the project,
list its path in the root `gradle.properties` as `kore.designModules=:brand:theme`. Separate multiple
paths with commas. The list also assigns the `design` layer to those modules unless their scripts explicitly
declare another layer.

Modules in `ui`, `app` and `navigation` can depend on `design`. Among projects with a known layer,
`design` can depend on `core` and other `design` modules. It also accepts layerless projects such as a BOM.
Keep `design` out of the dependencies of `domain`, `data`, `fixture` and `core`.

- **Theme.** Define concrete colors, typography, shapes and opacity values in `design`.
  Declare a `<Prefix>Theme(dark = …) { }` composable and an object with the same name that exposes
  `.colors`, `.typography`, `.shapes` and `.isDark`. The composable maps roles to Material’s
  `ColorScheme`, `Typography` and `Shapes` so Material components inherit the brand.
  Mark it with `@KoreTheme` from `com.keltam.kore`. Use a public top-level function with no overloads
  in its package, receiver, type parameters or context parameters. The last parameter is
  `content: @Composable () -> Unit`. Give all other parameters defaults. The CLI applies the theme at
  the app root and in generated previews. Screens read the object.
- **Colors.** Name each color by its role. Use `background` and `surface` for backgrounds, `textPrimary`
  and `textSecondary` for text, and `outline` and `divider` for borders. Use `brand` for fills, `accent`
  for text, icons and controls, and `accentContainer` for a subtle background.
  For each status (`success`, `warning`, `danger`, `info`), define `<status>` for the fill,
  `<status>Text` for status text with at least 4.5:1 contrast, `<status>Container` for its subtle background
  and `on<Status>` for content over the fill. Use the matching `on…` role for all content over a fill.
- **Typography, shapes and opacity.** Name Material and product roles. You can adjust the weight of a role.
  Define a named radius for each kind of component. Name opacity values, as in `Alpha.Disabled` and `Alpha.Hover`.
- **Components.** Group colors for all states in an `@Immutable` `data class <Component>Colors`.
  Declare `object <Component>Defaults` with a `fun colors(…): <Component>Colors` that reads the theme.
  Use this function as the default for the component’s `colors` parameter. Request variants through
  parameters such as `style`, `tone` or `selected`.
- **Exceptions.** A map, barcode, drawing, user-selected color or monospaced receipt style may need its
  own values. Name the element and annotate the smallest scope with `@OutsideTheme(reason = "…")`.
  Explain why the theme does not apply.

In this abbreviated example, `DemoTokens` groups brand roles and `demoTokens(dark)` selects the light
or dark palette. The example connects these roles to Material.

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
    val tokens = demoTokens(dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand, onPrimary = colors.onBrand,
        background = colors.background, onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(LocalDemoTokens provides tokens) {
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
    fun colors(tone: NoticeTone): NoticeColors = with(DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(infoText, infoContainer)
            NoticeTone.Warning -> NoticeColors(warningText, warningContainer)
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone),
) {
    Surface(color = colors.container) {
        Text(message, color = colors.text, style = DemoTheme.typography.bodyMedium)
    }
}

@OutsideTheme(reason = "The barcode reader requires black modules on a white background.")
private val barcodeInk = Color.Black
```

#### What Kore checks

In builds with `design`, Kore checks the sources KSP processes. On Multiplatform it checks only `commonMain`.
It skips UI code in target-specific source sets such as `androidMain` and `desktopMain`. In `ui` and `app`,
each diagnostic gives the file and line of the code to move to the theme.

| When Kore finds… | Use… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` or `shapes`, even with aliases, parentheses around the receiver or inside `with(MaterialTheme) { … }` | The corresponding role in `<Prefix>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` with numeric channels or Compose colors such as `Color.White` | A `<Prefix>Theme.colors` role. Kore allows `Color.Transparent` and `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefix>Theme.isDark`. |
| `fontSize`, `lineHeight`, `fontFamily` or `letterSpacing` arguments in recognizable Compose calls such as `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` or `copy` on a text style or typography role | A `<Prefix>Theme.typography` role. |
| `RoundedCornerShape` or `CutCornerShape` with dimensions outside the theme | A `<Prefix>Theme.shapes` shape. Kore allows `CircleShape` and shapes you build entirely from `<Prefix>Theme.shapes` values. |
| `copy(alpha = …)` with a numeric literal on a `Color` or theme color role | A named opacity value in `Alpha`. |

Kore skips comments, string text, generated sources, preview functions and classes that implement
`PreviewParameterProvider`, even through a supertype. It checks code inside `${…}` interpolations.
It uses KSP symbols to identify annotations and expand type aliases. You can apply Kore’s
`@OutsideTheme` to classes, functions and properties. `@file:OutsideTheme(reason = "reason")` covers
a file. Supply a nonblank reason.

KSP does not expose how every expression resolves. Kore uses visible imports, scopes and receivers
to identify calls. If a use matches a rule but its identity remains ambiguous, Kore warns even in `Strict`.
The analysis covers only some implicit receivers and Kotlin type inference. When these checks run,
Kore disables incremental KSP so the detector sees every source file in the compilation.
Adding or removing a declaration can change how a name resolves in another file.

In `design`, if the module declares a public `@Composable` named `<X>`, the `data class <X>Colors`
requires `@Immutable` and an `object <X>Defaults` with a `fun colors(…)` that returns this type.
Among public composables, only `<X>` can accept those colors. The theme may take its overall palette.
For example, `DemoTheme` can accept `DemoColors` without the component color requirements.
Check role selection, contrast and theme placement during visual review.

Kore validates the structure of the `@KoreTheme` signature independently of `designCheck`.

The default is `kore { designCheck = KoreModuleCheck.Strict }`. `KoreModuleCheck.Warn` reports warnings
and `KoreModuleCheck.Off` skips this validation in the project. Import `com.keltam.kore.gradle.KoreModuleCheck`
in your Gradle script. Builds without a design system skip theme rules. If an Android launcher configured
with `androidHost(…)` lacks KSP, `Strict` fails, `Warn` warns and continues, and `Off` skips the check.

## 6. HTTP clients

Enable `kore { networking() }` in the networking module and each module that declares an `@RemoteDS`
interface. Add a Ktor engine per platform. The JVM example uses `io.ktor:ktor-client-cio` with
`ktor-client-content-negotiation` and `ktor-serialization-kotlinx-json`. Match all Ktor versions.

```kotlin
import com.keltam.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

@HttpClientInstance(name = "notes")
internal fun notesClient(): HttpClient = HttpClient(CIO) {
    expectSuccess = true
    defaultRequest { url(urlString = "https://notes.example/") }
    install(plugin = ContentNegotiation) { json() }
}
```

The `@HttpClientInstance` function accepts no context parameters.
The trailing slash in the base URL lets the client resolve the interfaces’ relative paths.
The client and interface can live in different modules. At compile time, the app checks that it
can find each requested client and that each name has a single registration. Koin closes clients
registered with `@HttpClientInstance` when the application closes.

In tests, register a `fakeHttpClient` with the qualifier the interface requests.
The test client simulates the server and configures JSON. Check the request and the `NetworkOutput`
the data source returns without opening a connection.

## 7. Tests

Create the ViewModel inside `runKoreTest { }`, bind the dispatch function Kore generates and send an intent.
`awaitIdle(owner = viewModel)` waits for dispatch to finish. Add `@file:OptIn(KoreInternalApi::class)` to the
test file to use `bindKoreIntents`.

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

See [Unit, UI and integration tests](testing.md) for setup, effects, substates and errors.

The demo tests the app with Compose, Koin and a mock engine in three suites.

- [`AppTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppTest.kt)
  checks startup, note management through the driver and navigation between screens.
- [`AppChatTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppChatTest.kt)
  checks chat interactions, approval and rejection of changes, and loading errors.
- [`AppSpecTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppSpecTest.kt)
  validates Kore spec schemas and checks that serialized intents update the text field.
