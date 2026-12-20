# Notes desktop sample

[Español](README.es.md)

Notes is a Compose Multiplatform desktop app. CI builds and tests it against the Kore source in this repository.
A Ktor `MockEngine` handles requests in memory with a 400 ms delay so you can see the loading state.

Run these commands from the repository root with JDK 21.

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
- **`app`** implements the sidebar with `@KoreShell` and registers the `FakeServer` engine in Koin.
  The server keeps notes in memory across HTTP requests. The app tests use the same server implementation.

The build includes the `com.keltam.kore` plugin from this repository. The plugin adds dependencies, configures
KSP, uses each Gradle project path as the module ID and generates `koreModules` and `startKore` in the app package.
Both feature modules declare the network module as an `implementation` dependency. The app depends on both
features, and their generated modules include the network module.

## Try the screens

1. Open **Home** and wait for the initial list. Add a note, try adding it again with different capitalization,
   then delete a note.
2. Open **About**, check the note count and select **Reset notes**. Return to **Home** to see the initial list.
3. Open **Help** under **Home** and **Server details** under **About**. Switch between sections to see how
   `navigate(R) { restoreStack() }` restores each back stack.

The navigation guard for **Server details** checks whether the server responds. If the check fails, the host
clears the back stack and returns to Notes. **Mark as read** returns a result to the About back stack entry,
which displays a confirmation.

## Try the chat

Open **Chat** on the Notes screen. The app selects the client at startup. If `ANTHROPIC_API_KEY` is set,
the app uses the real client from `kore-agent`. The notes server runs in memory with either client.
To force offline mode, run `env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run`.

The offline client recognizes three commands.

- **Show notes** reads the screen with `kore_screen`.
- **Add: Groceries** asks for approval once and shows the text it will save. Notes can span multiple lines.
- **Clear notes** asks for approval for each deletion and shows the note ID and text.

Approve a new note and check that it appears in the list. Try again with different text and reject the request.
The second note should stay out of the list.

```bash
./gradlew :samples:desktop:app:run
./gradlew :samples:desktop:app:run --args="--styled-chat"
./gradlew :samples:desktop:app:run --args="--custom-chat"
./gradlew :samples:desktop:app:run --args="--voice"
```

The default chat uses `AgentChat` with an explicit configuration. The styled chat uses `AgentChatScaffold`
with custom colors and a header. The custom chat observes `AgentChatViewModel` and renders its own text UI.
All three variants compile with the app.

`--voice` enables Whisper on variants that use Kore controls. Speech recognition uses Kore's default language
(`en`). The first time you start dictation or voice mode, the backend prepares and caches the model.

## Tests

The Notes unit tests use Mokkery to mock the repository. `NotesScreenTest` enters and saves a note using the
real screen and ViewModel with a mock repository. `NotesRepositoryIntegrationTest` checks the POST request
and error mapping with the generated remote data source and `fakeHttpClient`.

The app tests register the fake server and offline chat client with voice disabled.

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
A local serializer exposes the resource variant, data and error message from `NotesUiState` to the driver.
