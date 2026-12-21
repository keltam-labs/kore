---
title: Development MCP
description: Inspect the project and operate a debuggable app from an MCP client.
---

Use `kore mcp` to search the project index and read the Kore spec. Connect a debuggable app with
the bridge enabled to inspect active screens, dispatch intents and navigate with the driver.

## Connect the project and app

1. Install the CLI version that matches the app’s Kore version. From the project root (the directory
   containing `kore.json`), register the server with Claude Code.

   ```sh
   claude mcp add kore -- kore mcp
   ```

   If the client runs from another directory, use an absolute path.

   ```sh
   claude mcp add kore -- kore mcp --dir /path/to/project
   ```

2. Add `kore.mcp=true` to the root `local.properties` or pass `-Pkore.mcp=true` at startup.
   The Gradle option takes precedence. In a `kore init` project, try Desktop with this command.

   ```sh
   ./gradlew :apps:main:run -Pkore.mcp=true -Pkore.ios=false
   ```

3. Open an MCP client session and call `kore_apps`. When your app appears, call
   `kore_screen`. If you open the CLI after the app, the bridge automatically retries the connection.

`startKore()` starts the bridge on enabled targets, including Android, Desktop (JVM) and Web (JS and Wasm).
On iOS the project tools work the same way, but there's no bridge. Test the app on another platform.
On Android the plugin includes the bridge in debuggable variants and adds a development manifest
with Internet permission and local WebSocket traffic without TLS. In a Kotlin Multiplatform app
with a separate Android launcher, apply the Kore plugin to the launcher and declare
`kore { androidHost(sharedPackage = "com.example.app") }` with the shared app's package.
Call the `startKore` function generated in the launcher’s `namespace`. The `kore init` template
includes this setup.

Disable the bridge with `-Pkore.mcp=false` when packaging a release. With `kore.mcp` enabled,
Gradle rejects distribution tasks you request directly on any platform. If a distribution task is a
dependency of `build`, `assemble` or a wrapper such as `releaseAll`, Gradle warns and skips that task.
You can still build for development. The driver may remain in common compilations while the option is on.

On Web, open the development server from `localhost`
or `127.0.0.1` so the browser enables Web Crypto. If you configured a CSP, allow
`ws://127.0.0.1:<port>` in `connect-src`.

On Android the bridge first tries to connect to `127.0.0.1:<port>`.
`kore mcp` sets up `adb reverse tcp:<port> tcp:<port>` for each new or reconnected device
that's ready. It looks for `adb` in `PATH`, then in `ANDROID_HOME`,
`ANDROID_SDK_ROOT` and the `sdk.dir` in `local.properties` if it contains an absolute path.
The CLI ignores relative `sdk.dir` paths with a warning on stderr. The MCP server remains
available if `adb` is missing. To connect a physical device, enable USB debugging,
connect it to the computer and authorize the debugging connection on the device.

If the loopback WebSocket fails to open on an emulator, the bridge also tries `10.0.2.2`. On Android
17 and later, access to that address may require the `ACCESS_LOCAL_NETWORK` runtime permission,
depending on your app’s target SDK. Prefer loopback with `adb reverse`, which works without it.

## Tools

Pass arguments as a JSON object. Fields in parentheses are optional.
`app`, `host`, `screen`, `type`, `to`, `query` and `id` are strings, `json` is an object and `refresh` is a boolean.

| Tool | Input | JSON output |
|---|---|---|
| `kore_apps` | `{}` | List of sessions. `id`, `name`, `platform` and `version` are strings. |
| `kore_screen` | (`app`) | Object with `app` (string) and `screens` (list of screens). |
| `kore_dispatch` | `app`, `type`, `json`, `screen`, (`host`) | Object with state, effects and navigation. |
| `kore_route` | `to`, (`app`, `host`) | Direct access, argument schema if direct, and intent path. |
| `kore_navigate` | `app`, `type`, `json` | Navigation object for the destination with serial name `type`. |
| `kore_back` | `app`, (`host`) | Navigation object. Without `host`, it goes back on the main host. |
| `kore_history` | (`app`) | List of navigation events. |
| `kore_spec` | (`app`, `refresh`) | Spec object with `schemaVersion` (integer) and `modules` (list of objects). |
| `kore_find` | `query`, (`refresh`) | List of index entries matching the ID, title or text. |
| `kore_explain` | `id` | Object with the index entry. Returns an MCP error for an unknown ID. |

### Choose the session

- **No apps.** Omit `app` in `kore_spec` to query the project spec. `kore_screen`, `kore_route` and
  `kore_history` return `no app connected` if the bridge is available.
- **One app.** You can omit `app` in `kore_screen`, `kore_route`, `kore_history` and `kore_spec`. They use the connected session.
- **Several apps.** Pass the session ID in `app` for those four tools. Get the ID with `kore_apps`.

`kore_dispatch`, `kore_navigate` and `kore_back` always require `app`. If the app reconnects, call
`kore_apps` again. The `kore://spec` resource returns the project spec as JSON, the same spec that `kore docs` reads.

`kore_find` and `kore_explain` query the project even when an app is connected. They use `docs/kore/index.jsonl`
if it exists and the project spec otherwise. The CLI can reuse the spec and index between queries.
Use `"refresh": true` in `kore_find` to reload the index, or in `kore_spec` with no apps to reload
the project spec from disk. A connected driver filters `kore_spec` on each call, regardless of `refresh`.

In the `kore_navigate` schema the app publishes, `type.enum` contains the navigable destinations.
`type.description` lists each destination on one line as `serial name: description` or just its serial name.

### Response fields

The CLI returns serialized JSON in `content[0].text`, with `content[0].type` set to `text`.
Check `isError` first. If it's `true`, the text contains an object with `code` and `message` for
bridge errors. Other failures, such as the CLI rejecting arguments, may arrive as plain text.

- A **route** has `type` (serial name, string) and `arguments` (object).
- A **route lookup** (`kore_route`) returns `to` (serial name), `direct` (boolean) and `path`.
  When `direct` is true, `inputSchema` describes the destination arguments. A path is a list of steps
  with string fields `host`, `screen`, `intent` and `to`. An empty list means you’re at the destination.
  `null` means the driver couldn’t find a usable path. The step’s `screen` is a route serial name.
  Get the instance ID for dispatch from `kore_screen` on that host.
- A **visible screen** has `host` and `screen` (strings), `route` (object),
  `description` (optional string), `stateAvailable` (boolean),
  `state` (JSON value or `null`), `stateShape` (optional object) and `intents` (list of objects). Each intent
  has `type` (string), `description` (optional string), `inputSchema` (optional object) and `navigatesTo`
  (list of navigable destinations with `name`, `type` and optional `description`). An excluded screen publishes
  only `host` and `excluded: true`.
- A **dispatch** has `stateAvailable`, `state` and, when available, `stateShape`, with the same types
  as on the screen. Each entry in `effects` includes `type` (simple name) and, when the effect is serializable,
  encoding succeeds and the destination is allowed, `content` with its fields. `navigation` lists the commands.
  The `error` object is optional. Each command has a `status` of `applied`, `redirected`, `cancelled`,
  `rejected` or `timed_out`. It may include `viewModel`, `action` and `kind` (strings), `route`
  (object or `null`) and `error` (object). A `timed_out` command includes only `status`.
- A **navigation** returns a `status` of `navigated` or `cancelled`.
  With `navigated`, it may include `route` (object or `null`) or `excluded: true` if the destination is excluded.
- A **history event** has `host`, `cause` and `moment` (strings), `from` (route or `null`) and `to` (route).
  It may include `viewModel` and `action` (strings).
- An **index entry** has `id`, `kind`, `module`, `title` and `text` (strings), `links` (list of strings)
  and, if the entry has an input schema, `schema` (object).

For example, this is the JSON from `kore_dispatch` after an intent updates state and emits an effect.

```json
{
  "stateAvailable": true,
  "state": { "count": 1 },
  "effects": [{ "type": "CountUpdated", "content": { "count": 1 } }],
  "navigation": []
}
```

This is the JSON from `kore_navigate` when opening the `note` destination.

```json
{
  "status": "navigated",
  "route": { "type": "note", "arguments": { "id": 42 } }
}
```

### Navigation and dispatch errors

In Kotlin, `KoreDriverErrorCode.wire` holds the code the client receives. The bridge collects
`driver.history()` and receives only changes to the visible navigation list.

In the app, `KoreDriver.call(name, arguments)` accepts arguments as a `JsonElement` containing an object.
It can return just an `error` field with two strings, `code` and
`message`. For example, if the app can't find a route when running `kore_navigate`, it returns the following.

```json
{"error":{"code":"unknown_route","message":"The requested route is not registered"}}
```

The bridge converts that result to an MCP error. The client receives `isError: true` and gets
the inner object when it decodes `content[0].text`.

```json
{"code":"unknown_route","message":"The requested route is not registered"}
```

If the arguments reach the app and a destination constraint fails, the client also receives
`isError: true`. For example, for an ID that must be positive, the decoded text might look like this.

```json
{"code":"validation","message":"/id: Must be positive"}
```

If `kore_dispatch` returns other fields alongside `error`, the bridge keeps the full result.
When `isError` is absent or `false`, check both `error` and the commands in `navigation`.

```json
{
  "stateAvailable": false,
  "state": null,
  "effects": [],
  "navigation": [],
  "error": {"code": "execution", "message": "Action failed"}
}
```

### Query the project from an agent

Ask the agent “Find Notes in the Kore index and explain the destination you find.”
The agent calls `kore_find` with `{"query":"Notes"}`, chooses the screen entry and passes its `id` to
`kore_explain`. With no app connected, it can use `kore_spec` to read the full project contract. With an app connected,
use the `kore://spec` resource for the project contract. `kore_spec` queries the app instead.
To generate a feature, ask the agent to run `kore new feature profile` in the terminal.

### Operate a debuggable app

Ask the agent to list sessions with `kore_apps`, then call `kore_screen` for the session you want.
For `kore_dispatch`, copy the top-level `app` and the `host` and `screen` from the matching entry in
`screens`. Choose a `type` from that entry’s `intents` and pass its arguments as an object in `json`.
Call `kore_screen` again to check the result.

App operations respect its guards, driver exclusions and `KoreDriverPolicy`.
If the session catalog omits a tool, the CLI returns `forbidden`. Denying `History` disables capture
of navigation events. If you deny `Spec` at connection time, the bridge can send the tool catalog
without sending the app’s spec. Project tools can still read files on disk.

If `Spec` is allowed at connection time, the bridge sends the full document for project documentation
and indexing, including declarations that `driver = false` or the policy hides from `kore_spec`.

## Files, port and credential

The WebSocket server listens on `127.0.0.1`. The default fixed port is **37941**.
If the port is busy, the CLI reports it on stderr and retries in the background.
Project tools remain available.
You can add this block to your `kore.json`, restart the CLI and rebuild the app.

```json
{
  "mcp": {
    "port": 37941,
    "module": "apps/main"
  }
}
```

`mcp.module` identifies the module that generates the spec, relative to the root. Omit it in
`kore init` projects or when the app is at the root. `kore docs --observed` uses the same directory.
For the project spec, the CLI runs `koreSpec` in Gradle. If the task emits
`kore-spec: sin-jvm`, it reads the module's `build/kore/kore-spec-captured.json`, which contains
the spec captured when the app connected. The client receives reports of Gradle failures.
Navigation events go to `build/kore/observed.jsonl`. Run `kore docs --observed`
to include them in diagrams.

The CLI and Gradle share `~/.kore/mcp/token`. On systems with POSIX permissions, the file has
permissions `0600` and its directory has permissions `0700`. Keep development builds and their
generated files private because they contain the project key. On Android, only debuggable
variants include the bridge, its key and the development manifest. If you develop two
projects at once, assign a different port to each one.
