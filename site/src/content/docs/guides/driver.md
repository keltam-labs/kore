---
title: Driver
description: Inspect and operate a Kore app from its own process.
---

Add `kore-driver` to the app module and each feature where KSP should generate state encoders.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-driver:0.2.0")
```

The dependency enables the integration. `startKore()` loads the generated registry and the outer
`KoreNavHost` connects to the same `KoreNavigation` as the driver. You can also group sibling
hosts in `KoreNavigationScope { … }`. If another window mounts a scope while that shared connection
is in use, it keeps its own router. When the window using the shared connection closes,
the first window still waiting takes it. Get `KoreDriver` from Koin.

## Inspect and dispatch

`screens()` returns a `List<KoreDriverScreen>` for all active hosts, including unnamed ones.
An `Excluded` entry exposes only its `host` key (`KoreHostKey`). A `Visible` entry also
includes the `screen` instance ID, a `KoreObservedRoute` with its `type` and `arguments`, a description,
state and available intents. Each `KoreDriverIntent` lists its type, description, `inputSchema` and
permitted destinations in `navigatesTo`. Screen and destination descriptions come from the route's
`@Description`.

`KoreDriverState.Encoded` holds the JSON value, including JSON `null`. Without a ViewModel or encoder,
the state is `Unavailable`. If encoding fails, `Unavailable.error` holds the exception. Both variants
include `shape` when the spec describes the state. Without a ViewModel the intent list is empty.

```kotlin
val driver = koin.get<KoreDriver>()
val main = driver.screens()
    .filterIsInstance<KoreDriverScreen.Visible>()
    .first { it.host == MainHost }
val result = driver.dispatch(
    type = "update-draft",
    json = """{"text":"Buy bread"}""",
    host = main.host,
    screen = main.screen,
)
```

`dispatch` and `back` take a `KoreHostKey` and default to `MainHost`. If you pass `screen`,
the driver checks the instance when processing the queued intent. Query the screen again if it
has changed. Dispatch has two outcomes.

- `KoreDriverDispatchResult.Rejected` guarantees the action did not run and will never run for this
  request. Retrying is safe. Examples include permission, decoding and validation failures that
  prevented the call to the handler.
- `KoreDriverDispatchResult.Handled` means the action may have run or may still run. Avoid blind
  retries. Check the error and any captured state, effects and navigation orders. If the action
  reaches an excluded destination, the state is `KoreDriverState.Excluded`.

| Dispatch outcome | Error codes | Retry guidance |
| --- | --- | --- |
| `Rejected` | `forbidden`, `unknown_intent`, `decoding`, `validation`, `stale`, `unavailable`, `timeout_not_started` | Safe to retry after correcting the cause. |
| `Handled` | `timeout_running`, `execution`, `stale`, `unavailable` | Check the app before retrying. The action may still run. |

Tool argument and host checks can also reject a request with `invalid_arguments` or `unknown_host`
before dispatch. Tool JSON omits the branch. If the screen instance changed (`stale`) or dispatch
became unavailable (`unavailable`), check the app before retrying.
Only the outer dispatch deadline can produce a timeout code. If a handler throws a timeout or
a rejection-only error, the driver reports `execution` and keeps the original cause in Kotlin.
Tool JSON preserves the primary error and visible captures even if reading or encoding state fails.

`KoreDriverError` carries a `KoreDriverErrorCode`, a message and the cause when available.
`code.wire` identifies the error in tool JSON.

The timeout includes time spent waiting in the intent queue and the router.

- `timeout_not_started` means the deadline expired before the queue started the turn. You can safely retry.
- `timeout_running` means the queue started the turn, possibly before binding or decoding finished.
  Avoid retrying. If the action fails after the timeout, the error goes to `UncaughtIntentErrors`.
- A navigation command with an unknown outcome appears as `timed_out`. It keeps its place in
  the router. Its JSON contains only the `status` field.

`navigate` and `back` go through the guards. In Kotlin, their result includes the outcome in `outcome`
when the destination is visible. `spec()` returns the filtered app contract. `history()` returns a
`Flow<List<KoreNavigationEvent>>`. It checks the policy when collection starts and on every router
emission. It emits only changes to the visible list. Use `driver.history().first()` for a snapshot.

## Find a route

Use `driver.route(to = "note")` or call `kore_route` with `{"to":"note"}`. Supply the route serial name.
The host defaults to `MainHost`. Unknown and hidden destinations return `unknown_route`.
An unknown or ambiguous host name returns `unknown_host`.

- When `direct` is `true`, pass `to` as the `type` of `kore_navigate` and build `json` from the destination's
  `inputSchema`. Navigation validates arguments and runs guards.
- `path` is the shortest intent path from the active screen, even when direct access is available.
  It is `[]` at the destination. Otherwise, it is `null` if the active screen is missing, hidden or lacks
  a live ViewModel, or if there is no path.
  Ties follow intent order in the spec, then the order of `navigatesTo`.
- Each step identifies the host where you must dispatch the intent. For example, in
  `{"host":"app.Panel","screen":"home","intent":"open","to":"note"}`, `screen` is the route serial name.
  Read `kore_screen` on that host for the instance ID and intent arguments. Pass the host and ID to
  `kore_dispatch`. Check the active screen again before continuing. The next step may use another host.
- The search stops at intermediate screens whose host depends on the window size. If a step's host
  has no name, `kore_route` returns `path: null`. Kotlin steps expose the host key directly.

`spec()` and `kore_spec` require `Spec` permission. They preserve the document version and order.
They include only visible screens, their graphs and visible targets in `navigatesTo`. They omit ViewModels
used only by hidden screens. A shared ViewModel lists an intent if at least one visible screen allows
dispatching it.

Even when `Spec` is denied, `kore_route` reveals the intents and destinations of visible screens along the path.
Each step requires `Screen` for both screens and `Dispatch` for the intent on the source screen.
`Navigate` controls direct access independently of whether an action can reach the destination.

## Tools and limits

`tools()` publishes the available names, descriptions and schemas. `call(name, arguments)` takes a
`JsonElement` containing an object and returns a `JsonElement`. Omit `arguments` for an empty object.
Parse text with `Json.parseToJsonElement(string = text)` before calling the tool.
Failures include `error.code` and `error.message`.

| Tool | Arguments |
| --- | --- |
| `kore_screen` | `{}` |
| `kore_dispatch` | `type`, `json`, `screen` and optional `host` |
| `kore_route` | `to` and optional `host` |
| `kore_navigate` | `type` and `json` |
| `kore_back` | Optional `host` |
| `kore_history` | `{}` |
| `kore_spec` | `{}` |

In tool calls, `json` is the arguments object. Copy the `host` string from `kore_screen`.
The key uses its fully qualified name or the name KSP generates for its graph.
You can also declare a unique `serialName` on the key.
Both `kore_screen` and `kore_history` omit entries for unnamed hosts.
For `kore_dispatch`, take the required `screen` value and choose the `type` from the intents
that `kore_screen` returns for that host. The tool schema stays the same when the screen changes
and the active host validates the intent.

Each entry in `Handled.effects` is a `KoreDriverEffect` with the original effect and its `content`.
Annotate the effect root and its variants with `@Serializable` to publish their fields, including defaults.
In `kore_dispatch`, every effect has a `type` and only `Encoded` includes `content`. A `data object` encodes
as `{}`. Without an encoder (`NoEncoder`), on encoding failure (`Failed`) or for an excluded destination
(`Excluded`), the tool publishes only the type. The failure stays in `Failed.error` and leaves the dispatch
error unchanged. Rejection returns `effects: []`. A timeout includes only emissions captured by the deadline.
Content follows the same visibility as the state and is encoded when the result is built, so keep effects immutable.

In `kore_navigate`, `inputSchema.properties.type` contains the `enum` of navigable destinations.
Its `description` lists the same destinations, one per line, in the format `serial name: description`.
If the description is missing, the line contains only the serial name.

`@Action(driver = false)` excludes an action. `@KoreScreen(driver = false)` excludes a screen.
Register a `KoreDriverPolicy` in Koin to evaluate permissions on each query and execution.
Without that registration, the policy allows all operations the annotations expose.

The driver checks the policy on each read. Changes during a call, for example by an app getter
or encoder, take effect on the next call. The current call can return data already read and
approved. `dispatch` rechecks permission immediately before running the handler.

```kotlin
startKore {
    modules(
        modules = module {
            single<KoreDriverPolicy> { KoreDriverPolicy { it !is KoreOperation.Navigate } }
        },
    )
}
```

The example restricts opening routes directly. Exclusions limit what the driver sees and requests.
An excluded screen hides its route, arguments, state and intents. The driver rejects direct navigation
to it and requests to dispatch its intents. An allowed action, a guard redirect or Back can reach that
screen if the app chooses. `kore_screen` shows that host as `{"host": …, "excluded": true}`.
Dispatch preserves the outcome of each command and omits the excluded route and state, but keeps
the effect types and the action error. `navigate` and `back` report `excluded` when the final destination
is excluded. Access to the spec and history has separate permissions.
