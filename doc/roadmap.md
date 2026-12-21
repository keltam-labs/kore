# Roadmap

[Español](roadmap.es.md)

At compile time, Kore checks your declarations and uses hints to find Koin registrations in other
modules. It generates code to dispatch MVI intents and register view models, use cases, repositories
and data sources in Koin. Call `startKore()` to load the modules. The [guide](guide.md) walks you
through the setup.

## Networking and coordination

Use `Output<T, E>` for typed results, `kore-sync` to queue repository calls and `kore-networking`
to make HTTP requests from data sources that KSP generates for `@RemoteDS` interfaces.
See the [0.9.0 plan](plan-0.9.0.md) and [HTTP clients](guide.md#6-http-clients).

## Layer dependencies

If you declare a module’s layer or Kore can infer it from the Gradle path, `check` runs
`koreCheckModules`. For example, a UI module can depend on another feature’s `domain` module,
but it can’t depend on that feature’s `ui` or `data` module.

By default, `moduleCheck` uses `KoreModuleCheck.Strict` and fails the build on violations.
`KoreModuleCheck.Warn` logs warnings and `KoreModuleCheck.Off` skips validation. The task writes
its report to `build/reports/kore/modules.txt` in the module.

These rules cover project dependencies declared in Gradle. KSP doesn’t check dependency direction in constructors,
supertypes or public signatures, either within a feature or across features. The proposed checks
would let the presentation layer use use cases and repository interfaces, keep infrastructure
out of the domain layer and require repositories to access APIs through data sources.

Two questions remain open for these source checks.

- How should Kore identify the layer of unannotated models and repository interfaces? It could
  use configurable package names (`…domain`, `…data`, `…presentation`) or Gradle modules.
- Should violations trigger a warning (`warn`) or fail the build (`strict`) by default?

## CLI

The [Kore CLI](../cli/README.md) generates code that follows the processor's rules.
These examples use the names from [CI](../.github/workflows/ci.yml).

| Command | Generated code |
|---|---|
| `kore new feature profile` | The `domain`, `data` and `ui` Gradle modules with the Kore plugin and an Android namespace per layer, entries in `settings.gradle.kts` and app dependencies |
| `kore new screen profile Detail` | `DetailRoute`, a screen contract (`DetailUiState`, `DetailUiIntent`, `DetailUiEffect`), a view model with an `@Action` for `Increment`, a `Stateful` screen, a preview and tests for the view model and screen |
| `kore new usecase profile Save --params --result` | `SaveUC` and a test with builders for `SaveUC.Params` and `SaveUC.Result` |
| `kore new repository profile Profile` | A domain interface, an implementation in `data`, a unit test with mocks, an integration test and a shared builder in `fixture` (Kore creates the module if needed) |
| `kore new api profile Profile` | An `@RemoteDS` interface, a domain model, a DTO, a mapper and a test with `fakeHttpClient` |

The counter screen has no `UiSubstate` declaration. Add one to the contract if your screen needs substates.

Use `--dry-run` to preview changes. The CLI can update project files such as `settings.gradle.kts`,
but it won’t overwrite a file it plans to create unless you pass `--force`. Feature names must
be unique even with `--force`.

The CLI bundles its templates and reads project settings from `kore.json`. If you define
`kore` under `[versions]` in `gradle/libs.versions.toml`, it must match `koreVersion` in `kore.json`.
See [installation](../README.md#cli) for release binaries and Go installation.
