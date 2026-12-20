# Kore CLI

[Español](README.es.md)

See the [installation guide](https://docs.keltam.com/kore/referencia/cli/#instalar) to configure
`GOPRIVATE`, authenticate Git and download the CLI binaries from the private repository.

If your project uses GitHub Packages, store `keltam.gpr.user` and `keltam.gpr.token` in
`~/.gradle/gradle.properties`. When `GITHUB_ACTIONS` is `true`, the generated project reads
`KORE_PACKAGES_USER` and `KORE_PACKAGES_TOKEN` from the environment. The workflow that `kore init`
generates passes them from `vars.KORE_PACKAGES_USER` and `secrets.KORE_PACKAGES_TOKEN`.
See [CI configuration](https://docs.keltam.com/kore/referencia/versiones/#configurar-ci).

To build from a checkout, use Go 1.26 or later. From `cli/`, run `go install ./cmd/kore` or
`go build -o kore ./cmd/kore`. The binary includes the templates and the Gradle wrapper.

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

`init` uses the project name as the directory. Use `--dir` to specify the exact destination path.
`kore init` uses the CLI version as the Kore version unless you specify `--kore-version`.
The `kore init` and `kore new` templates require Kore 0.3.0 or later. They also support 0.3.0
prereleases and `0.0.0-*` development builds. Before writing files, `kore new` checks that
`koreVersion` in `kore.json` matches `kore` in the `[versions]` section of `gradle/libs.versions.toml`.
If that entry is missing, the CLI uses only `kore.json`.

`--web` adds JS and Wasm. The app opens Notes with `KoreNavHost`. By default, the CLI generates the
`Public` and `Session` graphs and puts Notes and `SessionShell` in `Session`. With `--no-shell`,
Notes uses the `com.keltam.kore.navigation.Main` graph. The app's desktop test checks that Notes
appears at startup. It runs as part of `./gradlew build`.

`new screen` adds a typed route, a composable with `@KoreScreen` and its ViewModel. Without `--graph`,
the command uses the graph that the feature's screens share. A screen that omits the graph counts
as using Kore's `Main` graph. The command also uses `Main` for empty features and features with mixed
graphs. Use `--shell` to override the graph's shell for a screen and `--description` to generate
`@Description` on the route class.

`new graph` declares a graph in `navigation/routes`. Its `--shell` and `--host` options take existing
keys from that module. For nested objects, include the enclosing objects in the name, as in
`Graphs.Account`. Use `MainHost` for the default host. `new shell` creates a key with the `Shell`
suffix and a composable with `@KoreShell` in `apps/main`. To use a custom host, mount it in the app
with `KoreNavHost(host = …)`.

To test Kore with `./gradlew publishToMavenLocal`, use
`kore init … --kore-version 0.0.0-local --maven-local`. The `--maven-local` flag skips the CI workflow.

`--dry-run` shows the plan. `--json` returns `created`, `modified` and `next` and writes errors to
stderr as `{"error":"…"}`. With `--force`, the CLI can overwrite generated files. Review the plan
before using it on files you edited. `kore new` finds the project from any subdirectory through
`kore.json`. Even with `--force`, `new feature` requires a name with no existing directory or
registrations in the project.

If a write fails and Kore detects other changes during rollback, the error lists the paths it
leaves untouched. With `--json`, these paths also appear in `rollbackSkipped`.

`new usecase` generates builders for `--params` and `--result` in the test file in the `domain`
module's `commonTest` source set. Regenerating with `--force` keeps only the builders for the
requested types.

`new screen` generates a ViewModel test in `commonTest` and a screen test in `desktopTest`.
`new repository` generates a unit test with Mokkery and an integration test with the real store.
The builder that `data` and `ui` share lives in `fixture`. `new api` generates the `@RemoteDS`
contract, model, DTO and mapper. `<X>RemoteDSIntegrationTest` checks the GET request, mapping
and an HTTP error with `fakeHttpClient`. `init` includes a Robolectric startup test in
`apps/main/src/androidHostTest`. Run all three levels with `./gradlew desktopTest testAndroidHostTest`.

`new test` regenerates the test for a generated component. For a custom class with a supported
annotation, it creates an ignored test with steps for that type. Complete the scenario with your
class's dependencies and remove `@Ignore`. Run `kore --help` to see all commands.

New screens include a deep link pattern with the feature and screen name. To change it, run
`kore new screen notes Detail --deep-link "notes/detail/{id}"`. Each path placeholder adds a
required `String` argument to the route. To keep the default pattern, run
`kore new screen notes Detail --route-args id` to get `notes/detail/{id}`.

`kore init` configures the scheme and App Links with `--link-scheme` and `--link-domains`.
The default scheme uses the package name with each `_` replaced by `-`. The
[deep links guide](../site/src/content/docs/guias/deep-links.md) describes how each platform receives links.

## Document your app

```sh
kore docs
kore docs --check
kore docs --observed=navigation.jsonl
kore docs --spec kore-spec.json --out docs/kore
```

`kore docs` validates Kore spec v4 and generates `index.md`, one page per feature, Mermaid diagrams,
`llms.txt` and `index.jsonl`. The CLI also reads v2 and v3. It runs the app module's incremental
`koreSpec` task (`apps/main` in a project from `kore init`) and reads the path Gradle reports.
Use `--spec` to read a file without running Gradle.

Track `docs/kore`, including `.kore-docs.json`, in version control and run `kore docs --check` in CI.
The check compares the manifest and generated pages with the current spec and ignores unrelated
files. When regenerating docs, the CLI lists the obsolete pages it removes. Use `--force` to delete
an obsolete page that changed or lacks a hash in the manifest, replace an unrelated file or rebuild
an invalid manifest.

`--observed` adds dotted edges with the cause and host. Without a value, it reads
`build/kore/observed.jsonl` from the app module if the file exists. Each line contains one
`kore_history` event. The CLI resolves explicit paths from the current directory. It resolves
the default output path from the project root or from the current directory when you use
`--spec` alone.

If you change `doc/kore-spec.schema.json`, run `go generate` in `cli/` to update the schema
copy in the binary.

## MCP for development

Register the server from the project root with `claude mcp add kore -- kore mcp`.
Use `kore mcp --dir /path/to/project` to specify another directory. The executable serves MCP
over stdio and accepts a WebSocket connection from the debuggable app at `127.0.0.1:37941`.
Configure the port with `mcp.port` in [kore.json](../doc/kore.schema.json). See the
[MCP guide](../site/src/content/docs/guias/mcp.md) to enable the app and explore the tools.
