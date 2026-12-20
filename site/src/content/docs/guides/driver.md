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

Call `screens()` from a coroutine. Each visible screen includes the `host`, the `screen` instance ID,
the route with its serial name and arguments, and the available intents with their `inputSchema`
and `navigatesTo`. `kore_screen` includes `description` for the screen and each destination in
`navigatesTo` if the route class has a nonempty `@Description`. The intent description comes from
its own class. If KSP generated an encoder for the `@Serializable` `UiState`, the entry contains
its value in `state`. Otherwise, `stateAvailable` is `false` and `stateShape` describes the state
according to the spec.

```kotlin
val driver = koin.get<KoreDriver>()
val main = driver
    .screens()
    .getValue(key = "screens")
    .jsonArray
    .map { it.jsonObject }
    .first { it["host"]?.jsonPrimitive?.content == MainHost.serialName }
val result = driver.dispatch(
    type = "update-draft",
    json = """{"text":"Buy bread"}""",
    screen = main.getValue(key = "screen").jsonPrimitive.content,
)
```

`dispatch` uses the main host by default. It returns the resulting state, Kotlin effects and the
outcome of each navigation command. To choose another host, pass the ID from `screens()` as `host`.
In Kotlin, `screen` is optional. If you pass it, the driver checks the instance when it processes
the queued intent. If the instance has changed, it returns `stale`. Query the screen again before dispatching.

The timeout includes time spent waiting in the intent queue and the router.

- `timeout_not_started` means the driver removed the intent from the queue. You can safely retry.
- `timeout_running` means the intent had already started. Avoid retrying. If the action fails after
  the timeout, the error goes to `UncaughtIntentErrors`.
- A navigation command with an unknown outcome appears as `timed_out`. It keeps its place in
  the router. Its JSON contains only the `status` field.

`navigate` and `back` go through the guards. In Kotlin, their result includes the outcome in `outcome`
when the destination is visible. `history()` returns a flow of visible navigation events and `spec()`
returns the app's static contract.

## Tools and limits

`tools()` publishes the available names, descriptions and schemas. `call` accepts a JSON object or its
text representation and returns JSON. Failures include `error.code` and `error.message`.

| Tool | Arguments |
| --- | --- |
| `kore_screen` | `{}` |
| `kore_dispatch` | `type`, `json`, `screen` and optional `host` |
| `kore_navigate` | `type` and `json` |
| `kore_back` | Optional `host` |
| `kore_history` | `{}` |
| `kore_spec` | `{}` |

In tool calls, `json` is the arguments object and `host` is the fully qualified ID that `screens()`
returns. The key uses its fully qualified name or the name KSP generates for its graph.
You can also declare a unique `serialName` on the key. `screens()` skips unnamed hosts.
For `kore_dispatch`, take the required `screen` value and choose the `type` from the intents
that `kore_screen` returns for that host. The tool schema stays the same when the screen changes
and the active host validates the intent. The dispatch JSON result identifies each effect by type.

In `kore_navigate`, `inputSchema.properties.type` contains the `enum` of navigable destinations.
Its `description` lists the same destinations, one per line, in the format `serial name: description`.
If the description is missing, the line contains only the serial name.

`@Action(driver = false)` excludes an action. `@KoreScreen(driver = false)` excludes a screen.
Register a `KoreDriverPolicy` in Koin to evaluate permissions on each query and execution.
Without that registration, the policy allows all operations the annotations expose.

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
screen if the app chooses. `screens()` shows that host as `{"host": …, "excluded": true}`.
Dispatch preserves the outcome of each command and omits the excluded route and state, but keeps
the effects and the action error. `navigate` and `back` report `excluded` when the final destination
is excluded. Access to the spec and history has separate permissions.
