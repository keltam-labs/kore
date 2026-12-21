---
title: Agent chat
description: Set up Kore chat with configurable components or your own UI.
---

Add `kore-agent-ui` to the app. On Android, iOS, Desktop and Web you can put it in
`commonMain.dependencies`. In a Desktop JVM app, use the module's `dependencies` block.
Use the same version as the rest of Kore.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent-ui:0.2.0")
```

The app supplies an `LlmClient` and its navigation scope's `KoreDriver`. Register the client
in Koin and pass it in a module to `startKore`. The Kore plugin discovers the chat module and
registers its view model. If KSP doesn't have the driver on its classpath, add `kore-driver`
as a direct app dependency. See the [agent guide](/kore/guides/agent/) to choose the client
and connect your backend.

```kotlin
val chatDependencies = module {
    single<LlmClient> { client }
    single { AgentChatConfig(voiceLanguageTag = "en-US") }
}
startKore { modules(modules = chatDependencies) }
```

If you start Koin manually, load `AgentChatKore().koinModule` alongside the client and driver modules.
If you also load `koreModules`, use
`kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` to register the chat only once.

## Mount the chat

Inside a bounded container, render the chat alongside `KoreNavHost`, outside navigation entries.
That keeps the session alive as the destination changes. The chat mounts as a composable
and stays out of the driver's screen catalog.

With `LocalViewModelStoreOwner`, the chat lives until the owner's store clears. Without an external
owner, it lives until it leaves the composition.

```kotlin
Box(modifier = Modifier.fillMaxSize()) {
    KoreNavHost(start = NotesRoute)
    AgentChat(
        mode = AgentChatMode.Bubble,
        config = AgentChatConfig(voiceEnabled = false),
    )
}
```

- `Bubble` renders a draggable launcher that snaps to the edge and can collapse to a tab or
  expand. With focus on the launcher or tab, press Alt+arrow keys to move the bubble.
- `Panel` renders the conversation as a side panel over the container.
- `Embedded` fills the allotted space. Give it a bounded height, for example with
  `Modifier.heightIn(max = 480.dp)` inside a scrollable parent.

The view model takes the explicit `AgentChat` configuration when creating the session. If you
omit it, the view model uses the Koin registration or the defaults. `AgentChatConfig` lets you
adjust `systemPrompt` and `approvalPolicy` along with these values.

| Option | Default |
|---|---|
| `maxSteps` | 10 steps per turn. |
| `voiceEnabled` | `true`. The controls require an available recognizer. |
| `voiceLanguageTag` | `en` (BCP 47 tag). |
| `voiceFinalTimeout` | `null` uses the engine's cadence to set the timeout for dictation and voice mode. It allows 5 seconds for frequent partial results (`Live`, as on Web) and 60 seconds for partial results in chunks (`Chunked`, as with Whisper). |

## Customize the UI

Pass `AgentChatStyle` to configure colors, typography, shapes and spacing, and
`AgentChatStrings` for visible and accessibility text. To replace parts, request
`AgentChatViewModel` with `agentChatViewModel(owner = rememberAgentChatOwner())`, collect `uiStateFlow`
and connect `AgentChatScaffold` with `state = state` and `onIntent = model::execUiIntent`. The scaffold
offers the slots `header`, `messages`, `userMessage`, `assistantMessage`, `toolCall`, `approval`, `input`
and `empty`. You can reuse public components from `AgentChatDefaults` in your slots.

If you render the entire UI, use `items` for messages and steps, `input` for the draft,
`running` and `thinking` for progress, and `error` for failures. Send `UpdateInput`, `Send`,
`Cancel` or `Clear` to the view model via `execUiIntent`. `Clear` starts a new session.

## Confirm tool calls

The default policy allows `kore_screen`, `kore_route`, `kore_history` and `kore_spec`.
Dispatch, navigation and other tools wait for confirmation. The card shows the intent
description and its arguments, or the destination route and its arguments.
A custom UI can show the same text with `AgentChatApproval.description`. You can adjust
`AgentChatApprovalPolicy` from the app. The driver still applies its exclusions, filters
and active screen validation.

If the screen instance changes while approval is pending, `kore_dispatch` can return `stale`.
The tool's `screen` ID identifies the entry returned by `KoreDriver.screens()` in
`KoreDriverScreen.Visible.screen`. A ViewModel cancellation after the turn starts can also produce
`stale` or `unavailable`. Check the outcome before retrying.

In a custom UI, show `pendingApproval.description` and send
`AgentChatUiIntent.Approve(id = request.id)` or `AgentChatUiIntent.Reject(id = request.id)` with that
request's ID. The agent receives the rejection. For `kore_screen` to publish the state of a screen
the driver can operate, mark its `UiState` as `@Serializable` and control which fields you expose
to the model client.

## Enable voice

On Web, the chat uses the browser's recognizer by default. On Android, iOS or Desktop,
register a `SpeechRecognizer` in Koin with your platform's backend. Voice is enabled by default.
You can change its language with `voiceLanguageTag`.

With Whisper, request permission before starting to listen from the chat. You can request it
from an app control or replace the scaffold's `input` slot and intercept
`StartDictation` and `EnableVoiceMode`. Send the start intent only if `request()` returns `true`.

- **Android.** Check that the merged manifest includes `android.permission.RECORD_AUDIO`.
  Create `AndroidMicrophonePermission(activity = activity)` in `onCreate` and call `request()` from a user gesture.
- **iOS.** Include `NSMicrophoneUsageDescription` in `Info.plist` and call `IosMicrophonePermission.request()`.

If you try to listen without permission, Whisper returns `SpeechError.PermissionDenied`.
The built-in controls show the warning and let you keep typing. See the
[voice installation and permissions guide](/kore/guides/kore-speech/).

Dictation adds editable text to the draft. Voice mode sends the phrase when it detects silence,
pauses listening during the turn or approval and resumes if the mode is still active.
Use the chat controls to respond to approval requests. Keep text input available
when the microphone is unavailable.

If you render your own controls, observe `state.voice` and send these `AgentChatUiIntent` values
with `execUiIntent`.

- **Dictation.** `StartDictation` starts dictation, `StopDictation` requests the final result and
  `CancelDictation` cancels active dictation. If only voice mode is listening, it keeps listening and preserves the partial text.
- **Voice mode.** `EnableVoiceMode` turns on listening by turn and `DisableVoiceMode` turns it off.
- **When hiding the UI.** `StopListening` ends capture and keeps the conversation if the view model stays alive.
