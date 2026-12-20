# Roadmap

[Español](roadmap.es.md)

Kore generates MVI intent dispatch and Koin registrations for ViewModels, use cases, repositories,
data sources and HTTP remote data sources. It checks declaration structure at compile time.
Kore discovers modules through hints and the app loads them with `startKore()`.
The [guide](guide.md) walks through these pieces.

## Networking and coordination

Kore provides typed results with `Output<T, E>`, queued repositories with `kore-sync` and generated
HTTP data sources with `kore-networking`. See the [0.9.0 plan](plan-0.9.0.md) and
[HTTP clients](guide.md#6-http-clients).

## Layer dependencies

Kore does not yet check the direction of dependencies between layers. The proposed rules let the
presentation layer use use cases and repository interfaces, keep infrastructure out of the domain
layer and route repository access to APIs through data sources. The scope includes constructors,
supertypes and public signatures that KSP can see, including dependencies between features.

Two questions remain open.

- How does Kore identify the layer of unannotated models and repository interfaces? Options include
  configurable package names (`…domain`, `…data`, `…presentation`) and Gradle modules.
- Which severity applies by default? `warn` reports violations and `strict` fails the build.

## CLI

The [Kore CLI](../cli/README.md) generates code that follows the processor's rules.
These examples use the names from [CI](../.github/workflows/ci.yml).

| Command | Generated code |
|---|---|
| `kore new feature profile` | Gradle modules with the Kore plugin and layer packages, entries in `settings.gradle.kts` and app dependencies |
| `kore new screen profile Detail` | `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, a ViewModel with an initial `@Action`, a `Stateful` screen, a preview and ViewModel and UI tests |
| `kore new usecase profile Save --params --result` | A use case and a test with parameter and result builders |
| `kore new repository profile Profile` | A domain interface, a data layer implementation, a unit test with mocks and an integration test |
| `kore new api profile Profile` | An `@RemoteDS` interface, a domain model, a DTO, a mapper and a test with `fakeHttpClient` |

Use `--dry-run` to preview changes. The CLI protects existing files by default. `--force` allows
replacement of generated files. A new feature always needs an unused name.

The CLI reads project settings from `kore.json` and checks the Kore version against the version
catalog when it contains a `kore` entry. Kore ships the templates with the CLI.
See [installation](../README.md#cli) for release binaries and Go installation.
