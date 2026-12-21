# Notes desktop sample

[Español](README.es.md)

Notes is a desktop app built with Compose Multiplatform. CI builds and tests it against the Kore
source in this repository. A Ktor `MockEngine` handles HTTP requests in memory. The sample delays
each response by 400 ms so you can see the loading state.

Use JDK 21 and run these commands from the repository root.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:test :samples:desktop:feature:notes:test
```

## Modules

- **`core:network`** registers two HTTP clients with `@HttpClientInstance`. `NotesRemoteDS` uses the default
  client. `StatusRemoteDS` uses the `status` client to check server status and reset the notes.
- **`feature:notes`** maps the network DTO to `Note` with `@DtoMapper` and sends new notes as JSON.
  The repository uses `@SharedQueue` to process additions and deletions in order. Reads use `@Concurrent`
  so the screen can fetch notes while a write is in progress.
- **`feature:about`** contains the About screen and its ViewModel, which sends an app signal after a reset.
- **`navigation:routes`** declares the routes, the `NotesGraph` navigation graph and its shell key.
- **`app`** implements the sidebar with `@KoreShell` and registers the HTTP engine from `FakeServer` in Koin.
  The server keeps notes in memory across HTTP requests. The app tests use the same server implementation.

The sample uses this repository’s `com.keltam.kore` plugin. It adds dependencies, configures KSP
and uses each Gradle project path as the module ID. The plugin generates `startKore` in the app
package. KSP generates `koreModules` in the same package.

Both features declare `core:network` as an `implementation` dependency. The app depends on both
features, so Kore discovers the network module without a direct dependency from the app.

## Try the screens

1. In **Home**, wait for the list to load. Add a note, then try adding it again with different
   capitalization. Notes should flag the duplicate. Delete a note.
2. In **About**, check the note count and select **Reset notes**. Return to **Home** to see the original list.
3. Open **Help** from **Home**, then switch to **About** and open **Server details**. Switch back and
   forth. Each section keeps its place because the sidebar calls `navigate(route = …) { restoreStack() }`.

The navigation guard checks the server before opening **Server details**. If the check fails, the host
clears the back stack and returns to Notes. Otherwise, select **Mark as read** to send a result back
to the **About** entry on the back stack. **About** displays a confirmation.

## Try the chat

Open **Chat** on the Notes screen. At startup, the app selects `ClaudeClient` from `kore-agent`
if `ANTHROPIC_API_KEY` has a nonblank value. Otherwise it uses the offline client, `FakeNotesLlm`.
Both clients use the same in-memory notes server. To try the offline commands regardless of your
environment, run `env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run`.

The offline client reads the screen with `kore_screen` for each of these commands.

- **Show notes** lists all loaded notes, including those hidden by the screen’s filter.
- **Add: Groceries** shows the text and asks for approval once. You can enter multiple lines
  of text, up to 500 characters in total.
- **Clear notes** shows each note’s ID and text and asks you to approve each deletion separately.

Approve one addition and check that the note appears. Try again with different text and reject the
request. The list should still contain only the first of the two notes.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:run --args="--styled-chat"
./gradlew :samples:desktop:app:run --args="--custom-chat"
./gradlew :samples:desktop:app:run --args="--voice"
```

The app compiles all three chat variants. By default, it passes an explicit configuration to
`AgentChat`. With `--styled-chat`, it uses `AgentChatScaffold` with custom colors and a header.
With `--custom-chat`, it observes `AgentChatViewModel` and renders a custom text interface.

Use `--voice` with the default or styled chat to enable Whisper. Both use Kore’s default recognition
language (`en`). The first time you start dictation or voice mode, Whisper prepares and caches the
model. The initial download requires a network connection even with the offline chat client.

## Tests

The Notes unit tests use Mokkery to mock the repository. `NotesScreenTest` enters and saves a note using the
real screen and ViewModel with a mock repository. `NotesRepositoryIntegrationTest` checks the POST request
and error mapping with the generated remote data source and `fakeHttpClient`.

The app tests register the fake server and the offline chat client in Koin and disable voice input.

```kotlin
startKore {
    modules(
        serverModule(server = server),
        notesChatModule(
            llm = FakeNotesLlm(),
            config = AgentChatConfig(voiceEnabled = false),
        ),
    )
}
```

The tests control when the reset completes to verify that Notes reloads even if the user returns early.
They also cover successful and failed loads, chat queries, and approved and rejected changes.
The sample’s `NotesResourceSerializer` gives the driver access to the resource variant, data and error
message in `NotesUiState`.
