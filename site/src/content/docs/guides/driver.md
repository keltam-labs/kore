---
title: Driver
description: Inspect and control a Kore app from within its own process.
---

Add `kore-driver` to the app module and each feature where KSP should generate state encoders.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-driver:0.2.0")
```

Once you add the dependency, `startKore()` loads the generated registry. Get `KoreDriver` from Koin.
The outermost `KoreNavHost` shares its `KoreNavigation` instance with the driver. To share a scope
across sibling hosts, wrap them in `KoreNavigationScope { … }`.

If another window opens a scope while the shared connection is busy, that window uses its own
router. When the window holding the connection closes, the first window still waiting takes over.

## Inspect and dispatch

`screens()` returns a `List<KoreDriverScreen>` for all active hosts, including unnamed ones.
An `Excluded` entry exposes only its `host` key (`KoreHostKey`). A `Visible` entry also
includes the `screen` instance ID, a `KoreObservedRoute` with its `type` and `arguments`, a description,
state and available intents. Each `KoreDriverIntent` lists its type, description and `inputSchema`.
Of the destinations declared by the action, `navigatesTo` lists only those the driver can see
and navigate to directly. Kore reads screen and destination descriptions from `@Description`
on the route.

`KoreDriverState.Encoded` holds the JSON value, including JSON `null`. Without a ViewModel or encoder,
the state is `Unavailable`. If reading or encoding the state fails, `Unavailable.error` holds the exception. Both variants
include `shape` when the spec describes the state. Without a view model, the intent list is empty.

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

A tool can reject the arguments (`invalid_arguments`) or host (`unknown_host`) before dispatch.
Tool JSON doesn’t distinguish `Rejected` from `Handled`. For `stale` or `unavailable`, check the app
before retrying because either outcome can carry these codes.

Only the dispatch deadline can produce a timeout code. If a handler throws a timeout or an error
reserved for rejected requests, the driver reports `execution` and retains the cause in Kotlin.
Even if reading or encoding state fails, tool JSON preserves the primary error and any visible
effects and navigation commands.

`KoreDriverError` carries a `KoreDriverErrorCode`, a message and the cause when available.
`code.wire` identifies the error in tool JSON.

The default `dispatch` timeout is five seconds, including time in the intent queue and the router.

- `timeout_not_started` means the deadline expired before the queue started the turn. You can safely retry.
- `timeout_running` means the queue started the turn, possibly before binding or decoding finished.
  Avoid retrying. If the action fails after the timeout, the error goes to `UncaughtIntentErrors`.
- A navigation command with an unknown outcome appears as `timed_out`. It keeps its place in
  the router. Its JSON contains only the `status` field.

`navigate` and `back` run the navigation guards. For visible destinations, read `outcome` on the
Kotlin result. `spec()` returns the filtered app contract.

`history()` returns a `Flow<List<KoreNavigationEvent>>` of visible events from the last 50 completed
navigations in the scope. The driver checks the policy when collection starts and on each router
emission. It emits only changes to the visible list. Use `driver.history().first()` for a snapshot.

## Find a route

Use `driver.route(to = "note")` or call `kore_route` with `{"to":"note"}`. Supply the route serial name.
The host defaults to `MainHost`. Unknown and hidden destinations return `unknown_route`.
An unknown or ambiguous host name returns `unknown_host`.

- When `direct` is `true`, pass `to` as the `type` of `kore_navigate` and build `json` from the destination's
  `inputSchema`. Navigation validates arguments and runs guards.
- `path` is the shortest intent path from the active screen, even when direct access is available.
  It is `[]` at the destination. Otherwise, it is `null` if the active screen is missing, hidden or lacks
  a live ViewModel, or if the driver finds no sequence of intents that reaches the destination.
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
The driver looks for an explicit `serialName` on the host key first, then a qualified host name
from the graph KSP generates. As a last resort it uses the key’s fully qualified class name, which
is unavailable on JS and Wasm. Give each host a unique name. Both `kore_screen` and `kore_history`
omit entries for unnamed hosts.

For `kore_dispatch`, take the required `screen` value and choose the `type` from the intents
that `kore_screen` returns for that host. The tool schema stays the same when the screen changes
and the active host validates the intent.

Each entry in `Handled.effects` is a `KoreDriverEffect` with the original effect and its `content`.
To expose effect fields, including defaults, annotate your `UiEffect` hierarchy with
`@Serializable`, including the sealed root and all concrete variants. Use final classes or objects
for the variants. All types must be accessible to the generated module and have no type parameters.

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

The driver checks the policy on each read. A getter or encoder can change the policy during a call.
The next call reflects the change. Checks later in the current call can also see it, but the driver
may still return data it has already read and approved. `dispatch` checks permission again just before
running the handler.

```kotlin
startKore {
    modules(
        modules = module {
            single<KoreDriverPolicy> { KoreDriverPolicy { it !is KoreOperation.Navigate } }
        },
    )
}
```

This policy blocks all direct navigation through the driver. An excluded screen hides its route,
arguments, state and intents. The driver rejects direct navigation to that screen and attempts to
dispatch its intents. An allowed action, a guard redirect or Back can still take the app there.

For a named host, `kore_screen` returns `{"host": …, "excluded": true}`. Dispatch preserves each
command’s status, effect types and any action error, but hides the excluded route and state.
`kore_navigate` and `kore_back` return `excluded: true` for an excluded final destination.
In Kotlin, `excluded` is `true` and `outcome` is `null` in this case. The spec and history have separate permissions.
