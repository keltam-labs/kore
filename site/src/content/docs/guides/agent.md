---
title: Embedded agent
description: Integrate an assistant that inspects and operates your app with Kore tools.
---

Add the optional module to `commonMain` using the same Kore version as the app.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent:0.2.0")
```

Pass the `KoreDriver` from your app’s navigation scope to `KoreAgent`. The agent sends the model
the driver’s tool catalog and runs tool calls in order. Your app sets the instructions and decides
which calls to allow. To build the interface, see the [chat guide](/kore/guides/kore-agent-ui/).

The model receives tool JSON. In `kore_dispatch` it sees each effect type and, when available,
the serialized fields in `effects[].content`.

To reach a destination, the model can call `kore_route` with its serial name in `to`.
If `direct` is `true`, `inputSchema` describes the arguments for `kore_navigate`. To follow `path`,
look up each step’s `host` in `kore_screen` and pass its current `screen` ID to `kore_dispatch`.
The step itself gives the route’s serial name in `screen`.

If your app queries the [driver](/kore/guides/driver/) directly,
use `KoreDriverScreen.Visible.host` for Kotlin dispatch and the `host` string from `kore_screen` for tool calls.

```kotlin
import com.keltam.kore.agent.ClaudeClient
import com.keltam.kore.agent.KoreAgent
import com.keltam.kore.driver.KoreDriver

val client = ClaudeClient(
    baseUrl = "https://api.miapp.com/llm",
    headers = { mapOf(pair = "Authorization" to "Bearer ${session.token}") },
)
val agent = KoreAgent(
    driver = koin.get<KoreDriver>(),
    llm = client,
    system = "You are the Notes assistant.",
    maxSteps = 10,
    beforeCall = { call -> confirmInApp(call = call) },
)
```

In production, keep the API key on your server. With the `baseUrl` above, your backend receives
`POST /llm/v1/messages`, authenticates the app and calls Claude. `ClaudeClient` invokes the suspending
`headers` function once per `complete` call and reuses the headers for retries.

Use `ClaudeClient(apiKey = environmentKey)` for direct API access only during development. Browser
requests expose the key. Call `client.close()` at the end of the session.

- `agent.send(text = text)` suspends until the turn ends. A second concurrent send fails with
  `IllegalStateException`.
- `agent.messages` is a `StateFlow` with the text, call statuses, results and errors. The app can
  collect it to show progress.
- `beforeCall` can suspend to request confirmation. If it returns `false`, the model receives an
  error result for that call. Driver restrictions still apply.
- `maxSteps` must be positive. It limits the number of model responses per turn, including pauses.
  If the agent reaches the limit without finishing, it reports an error in `messages`.
- The history keeps the user's message and each batch of tool calls with its results.
  If the last message in the history is from the user, the next `send` appends its text to that
  message after any results it contains.
- `agent.cancel()` requests cancellation. The agent skips calls that haven’t started. If `kore_dispatch`,
  `kore_navigate` or `kore_back` has started, the agent waits for the result and publishes it in `messages`
  without querying the model again. The driver’s dispatch timeout still applies. Cancellation preserves
  completed actions and the turn’s progress. History retains the results of interrupted batches and
  records an error for each call without a result.

To connect another provider, implement the suspending method `LlmClient.complete(request: LlmRequest): LlmResponse`.
Map the roles, content and tools to the provider’s format. Return the assistant’s content blocks and
`LlmStopReason`. Wrap provider-specific blocks in `LlmBlock.Opaque` and send them back unchanged
when they appear in the history.
