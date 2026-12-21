---
title: Embedded agent
description: Integrate an assistant that inspects and operates your app with Kore tools.
---

Add the optional module to `commonMain` using the same Kore version as the app.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent:0.2.0")
```

Create a `KoreAgent` with the `KoreDriver` from the app's navigation scope.
The agent offers the driver tools to the model and executes calls in order.
The app supplies instructions and permissions. To build a UI with Kore components,
see the [chat guide](/kore/guides/kore-agent-ui/).

The model receives tool JSON. In `kore_dispatch` it sees each effect type and, when available,
the serialized fields in `effects[].content`.

To reach a destination, the model can call `kore_route` with its serial name in `to`.
When `direct` is `true`, `inputSchema` describes the arguments for `kore_navigate`. To follow `path`,
read `kore_screen` before each step and use the instance ID for dispatch.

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

In production, the backend receives `POST /llm/v1/messages`, authenticates the app and calls Claude
with the key it stores on the server. `headers` can suspend and runs once per call to `complete`.
Retries reuse those headers.
Use `ClaudeClient(apiKey = environmentKey)` with the direct API only during development. In a browser,
requests expose the key.
Close the client with `client.close()` when the session ends.

- `agent.send(text = text)` suspends until the turn ends. A second concurrent send fails with
  `IllegalStateException`.
- `agent.messages` is a `StateFlow` with the text, call statuses, results and errors. The app can
  collect it to show progress.
- `beforeCall` can suspend to request confirmation. If it returns `false`, the model receives an
  error result for that call. Driver restrictions still apply.
- `maxSteps` limits model responses per turn, including pauses.
- The history keeps the user's message and each batch of tool calls with its results.
  If the last message in the history is from the user, the next `send` appends its text to that
  message after any results it contains.
- `agent.cancel()` cancels the active turn. If it interrupts a batch, the history keeps the available
  results and records an error for each call without a result. Completed actions retain their effects
  and `messages` keeps the turn's progress.

To connect another provider, implement `LlmClient.complete(request: LlmRequest): LlmResponse`.
Translate the request's roles, content and tools and return the assistant blocks with their
`LlmStopReason`. Use `LlmBlock.Opaque` to preserve provider-specific blocks and return them
unchanged when they appear in the history.
