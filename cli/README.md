# Kore CLI

[Español](README.es.md)

The `keltam-labs/kore` repository is public. You can install the CLI with Go 1.26 or later
or download binaries from [GitHub Releases](https://github.com/keltam-labs/kore/releases)
without signing in.

```sh
go install github.com/keltam-labs/kore/cli/cmd/kore@v0.3.0
```

To download the plugin and Maven artifacts, use a personal access token (classic) with `read:packages`
from your GitHub account. GitHub Packages requires a classic token even for public packages and
rejects fine-grained tokens.

Set `keltam.gpr.user` and `keltam.gpr.token` in
`~/.gradle/gradle.properties`. When `GITHUB_ACTIONS` is `true`, the generated project reads
`KORE_PACKAGES_USER` and `KORE_PACKAGES_TOKEN` from the environment. The workflow that `kore init`
creates sets them from `vars.KORE_PACKAGES_USER` and `secrets.KORE_PACKAGES_TOKEN`.
See [CI configuration](https://docs.keltam.com/kore/reference/versions/#configure-ci).

To build from source, install Go 1.26 or later and run `go install ./cmd/kore` or
`go build -o kore ./cmd/kore` from `cli/`. The binary includes the templates and the Gradle wrapper.

The following commands create a Notes app and add a profile feature. Make sure `kore` is on your `PATH`.

```sh
kore init Notes --package com.example.notes --web
cd Notes
kore new feature profile
kore new shell Profile
kore new graph Account --shell SessionShell --host MainHost
kore new screen profile Detail --graph Account --shell ProfileShell
kore new usecase profile Save --params --result
kore new repository profile Profile
kore new datasource profile Cache --local
kore new datasource profile Profile --remote
kore new api profile Profile
kore new test profile DetailViewModel --force
```

By default, `kore init` creates a directory with the project name and uses the CLI version for Kore.
Use `--dir` to set the destination path and `--kore-version` to select a different version.

The templates for `kore init` and `kore new` require Kore 0.3.0 or later. They also accept 0.3.0
prereleases and `0.0.0-*` development builds. Both commands reject a Kore major or minor version
newer than the CLI’s. Before writing files, `kore new` checks that `koreVersion` in `kore.json`
matches `kore` under `[versions]` in `gradle/libs.versions.toml`. If the catalog has no such entry,
the CLI uses `kore.json` alone.

`--web` adds JS and Wasm browser targets. The app opens Notes in `KoreNavHost`. By default,
`kore init` creates the `Public` and `Session` graphs and assigns Notes to `Session`, which uses
`SessionShell`. With `--no-shell`, Notes uses `com.keltam.kore.navigation.Main`.
The desktop test in `./gradlew build` checks that Notes appears at startup.

`new screen` creates a typed route, a composable annotated with `@KoreScreen` and a view model.
If you omit `--graph`, the CLI uses the graph shared by all screens in the feature. It counts a
screen with no explicit graph as part of `Main` and falls back to `Main` if the feature has no
screens or uses multiple graphs. Use `--shell` to override the graph’s shell for this screen and
`--description` to add `@Description` to the route class.

`new graph` declares a graph in `navigation/routes`. Pass existing keys from that module to
`--shell` and `--host`. Qualify nested objects with their enclosing names, as in `Graphs.Account`.
Use `MainHost` for the default host. For a custom host, mount `KoreNavHost` in the app with
`start = …` and `host = …`. `new shell` creates a key ending in `Shell` in `navigation/routes`
and a composable annotated with `@KoreShell` in `apps/main`.

To test a local build, run `./gradlew publishToMavenLocal` in the Kore repository, then use
`kore init … --kore-version 0.0.0-local --maven-local`. With `--maven-local`, the CLI skips
CI workflow generation.

For `init` and `new`, use `--dry-run` to preview changes. With `--json`, the CLI reports
`created`, `modified` and `next` and writes errors to stderr as `{"error":"…"}`.
Review the plan before using `--force`, which can overwrite edits to generated files.
Run `kore new` from any subdirectory. It searches parent directories for `kore.json`.
Even with `--force`, `new feature` rejects a name that already has a directory or project registrations.

If a write fails, the CLI tries to undo its changes. It skips files that changed in the meantime
and lists their paths in the error. With `--json`, look for `rollbackSkipped`.

The generators include tests and test data.

- `new usecase` adds builders for `--params` and `--result` to the test file in the `domain`
  module’s `commonTest` source set. With `--force`, it keeps only the builders you request.
- `new screen` adds a view model test in `commonTest` and a screen test in `desktopTest`.
- `new repository` adds a unit test with Mokkery and an integration test with the real in-memory
  store. The `fixture` module holds the builder that `data` and `ui` share.
- `new api` creates the `@RemoteDS` contract, model, DTO and mapper. `<X>RemoteDSIntegrationTest`
  uses `fakeHttpClient` to check the GET request, mapping and an HTTP error. Set the API base URL
  in `core/network` before calling the service.
- `init` adds a Robolectric startup test in `apps/main/src/androidHostTest`.

Run unit, UI and integration tests with `./gradlew desktopTest testAndroidHostTest`.

Use `new test` to regenerate a test for a CLI-generated component. For a custom class with a supported
annotation, the CLI creates a test marked `@Ignore` with instructions for that type. Supply the
class’s dependencies, complete the scenario and remove `@Ignore`. Run `kore --help` for all commands.

By default, `new screen` builds the deep link pattern from the feature and screen names. To set your own
pattern, run `kore new screen notes Detail --deep-link "notes/detail/{id}"`. Each placeholder adds a
required `String` argument to the route. To append an argument to the default pattern, use
`kore new screen notes Detail --route-args id`. Both examples produce `notes/detail/{id}`.
Choose one of the two flags per screen.

Use `--link-scheme` and `--link-domains` with `kore init` to configure the scheme and App Links.
The default scheme uses the package name with each `_` replaced by `-`. The
[deep links guide](../site/src/content/docs/guides/deep-links.md) explains how each platform receives links.

## Document your app

```sh
kore docs
kore docs --check
kore docs --observed=navigation.jsonl
kore docs --spec kore-spec.json --out docs/kore
```

`kore docs` validates the Kore spec against the v4 schema and generates `index.md`, a page for each
feature, Mermaid diagrams, `llms.txt` and `index.jsonl`. The CLI converts v2 and v3 input to v4 in memory
before validation. By default it runs the app module’s
incremental `koreSpec` task (`:apps:main:koreSpec` in a generated project) and reads the file
at the path Gradle reports. If the task reports no JVM target, the CLI looks for
`build/kore/kore-spec-captured.json` in that module. Connect the debuggable app to `kore mcp`
to capture it. To read a file directly and skip Gradle, pass `--spec`.

Commit `docs/kore`, including `.kore-docs.json`, and run `kore docs --check` in CI. The check
compares the manifest and generated files against the current spec and ignores unrelated files.
When you regenerate the docs, the CLI lists the obsolete pages it removes. Use `--force` to remove
an obsolete page you edited or one whose hash is missing from the manifest, overwrite an unrelated
file or rebuild an invalid manifest.

Use `--observed` to show recorded navigation as dotted arrows labeled with the cause and host.
Each JSONL line must contain one `kore_history` event. Without a filename, the CLI reads
`build/kore/observed.jsonl` in the app module if it exists. Relative paths you supply start
in the current directory. By default, the CLI writes to `docs/kore` under the project root.
If you pass `--spec` outside a project, it writes to `docs/kore` under the current directory.

If you change `doc/kore-spec.schema.json`, run `go generate` in `cli/` to update the schema
copy in the binary.

## MCP for development

Register the server from the project root with `claude mcp add kore -- kore mcp`.
Use `kore mcp --dir /path/to/project` to specify another directory. The executable serves MCP
over stdio and accepts a WebSocket connection from the debuggable app at `127.0.0.1:37941`.
Configure the port with `mcp.port` in [kore.json](../doc/kore.schema.json). See the
[MCP guide](../site/src/content/docs/guides/mcp.md) to enable the bridge in your app and explore the tools.
