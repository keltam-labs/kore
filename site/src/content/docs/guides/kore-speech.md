---
title: Dictation and voice mode
description: Capture text and phrases by turn on Android, iOS, Desktop and Web.
---

Add `kore-speech` to `commonMain.dependencies` or to `dependencies` in a JVM app.
Use the same version as the rest of Kore.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-speech:0.2.0")
```

Use `KoreSpeech.recognizer()` on Web JS and Wasm. On Android, iOS and Desktop, inject a
platform `SpeechRecognizer`. To use Whisper, add the following dependency only to the
source sets for those platforms.

```kotlin
implementation("com.keltam.kore:kore-speech-whisper:0.2.0")
```

| Platform | Engine, installation and permissions |
|---|---|
| Android | Whisper requires minSdk 26. Create `KoreSpeechWhisper.recognizer(context = context)`. The backend manifest declares `RECORD_AUDIO`. Create `AndroidMicrophonePermission(activity = activity)` in `onCreate` and call `request()` from a user action before listening. |
| iOS | Create `KoreSpeechWhisper.recognizer()`. Add `NSMicrophoneUsageDescription` to the app's `Info.plist` and request access with `IosMicrophonePermission.request()` before listening. |
| Desktop | Use JVM 21 with Whisper and create `KoreSpeechWhisper.recognizer()`. The backend supports macOS on Apple Silicon, Windows x64 and Linux x64. When packaging on macOS, include `NSMicrophoneUsageDescription` and enable `com.apple.security.device.audio-input` if you use App Sandbox. Check microphone access in system settings. |
| Web JS and Wasm | `KoreSpeech.recognizer()` detects `SpeechRecognition` or `webkitSpeechRecognition`. Serve the app in a secure context and start from a user gesture. The browser manages permission and may use a remote speech recognition service. |

On Android and iOS, start listening when `request()` returns `true`.
The base module still supports Android 24 and JVM 17. Keep text input available when the engine
is unavailable or the user denies permission.

## Prepare Whisper

Keep one recognizer instance per app. Whisper processes audio locally. The first session may
download the model. Observe `SpeechEvent.Preparing` to report progress or call
`prepare { progress -> … }` when enabling voice. The backend checks the model's size and SHA-256
and reuses a valid cache. `WhisperConfig` lets you choose the model and its cache.
Download, verification and native loading form one shared task. Canceling listening releases
the microphone even if loading continues. `cancelPreparation()` cancels the task for everyone
waiting for it. If native loading has started, task cancellation waits for that call to finish.

## Dictate and collect phrases

Use a BCP 47 tag such as `en-US` when starting a session. Web receives the full tag and
Whisper takes the base language. Controllers run in the UI scope. Call them from the same
serialized context that processes their updates.

```kotlin
val dictation = DictationController(
    speechRecognizer = recognizer,
    scope = scope,
    currentText = { text },
    onUpdate = { update -> update.text?.let { text = it } },
)
// From the dictation button
dictation.start(languageTag = "en-US")
```

When the user types during dictation, update the text and call `onUserTyped()`.
Use `stop()` to request the final result and `cancel()` to cancel the session.

```kotlin
val voiceMode = VoiceModeController(
    speechRecognizer = recognizer,
    scope = scope,
    onUpdate = { update -> update.utterance?.let { onPhrase(it) } },
)
// From the voice mode button
voiceMode.start(languageTag = "en-US")
```

`VoiceModeController` delivers phrases when it detects silence. Adjust the criteria with
`VoiceSilence`. The app decides what to do with each phrase and can use `pause()` and `resume()`
while handling a turn. Stop capture when you leave the UI. Keep one session on the recognizer.
If you use `SpeechRecognizer.listen()` directly, collect its events and cancel collection
to release capture.

If the engine recognizes quiet speech below the level threshold, the first partial result starts
the silence timer and the phrase duration limit. With level readings and partial results in
chunks, late transcripts don't extend that wait.

The first `Transcribing` starts the timeout for receiving the final result. If the engine returns
to `Listening` and voice mode requests a stop due to silence, it gets a full `finalTimeout`
from that request. In dictation, requesting a stop after `Transcribing` keeps the timeout
already in progress.

When the engine attaches audio, `DictationUpdate.audio` and `VoiceModeUpdate.audio` deliver
the event's PCM. Voice mode publishes new audio even when the text repeats, without restarting
the pause. `SpeechAudio.size` gives the number of 16-bit mono samples, `sampleRate` gives
the frequency in Hz and `toShortArray()` returns a copy. In dictation, Whisper delivers
the last transcribed window of up to 30 seconds.

To combine these actions with the conversation and confirmations, see the
[chat guide](/kore/guides/kore-agent-ui/).

## Wake word

Configure the greeting, name, variants and phrases that work on their own.
The greeting and name can contain several words.
By default, the name alone activates listening only if it's all the user said. With the greeting
followed by the name, the command is the text that follows the phrase.

On Android, iOS and Desktop, use `KoreSpeechWhisper.wakeWordRecognizer()` for an app that only
uses wake word detection. On Android, pass the `context`. If the app also uses dictation, create
the listener from its `WhisperSpeechRecognizer` instance to share model preparation.
On Web JS and Wasm, `KoreSpeech.wakeWordRecognizer().checkAvailability()` reports that wake word
detection is unavailable.

```kotlin
val wakeWord = WakeWord(
    greeting = "Hey",
    name = "Luma",
    greetings = setOf(element = "Hello"),
    nameVariants = setOf(element = "Louna"),
    wholePhrases = setOf(element = "Luma"),
)
val activation = dictationRecognizer.wakeWordRecognizer()
val detector = WakeWordDetector(
    recognizer = activation,
    wakeWord = wakeWord,
    scope = scope,
) { match ->
    // “Hey Luma, open the list” yields “open the list”.
    match.command?.let { onCommand(it) }
}

// After checking availability and getting microphone permission
detector.start(languageTag = "en-US")
```

Observe `detector.state` to show the listening status or error. If the phrase arrives alone,
the detector switches to `AwaitingCommand` when it starts waiting. The app can mute its own
voice and keep listening. If the phrase and command arrive in the same chunk, the detector
goes directly from `Listening` to `Off`.

The detector releases the microphone and switches to `Off` before calling `onDetected`, including
when the wait expires without a command. Call `start()` again to resume listening and `stop()`
when leaving the UI or before starting dictation or voice mode.

Whisper measures the microphone level and prepares the model with the first speech chunk.
If the model isn't cached yet, preparation downloads the model file. Wake word detection
transcribes each chunk on the device without passing the phrase as a hint. If the same chunk
contains both the phrase and the command, the detector delivers the command immediately.
If it detects only the phrase, it waits up to three seconds for the command to start.
Repeating the phrase alone restarts that wait once.
For a long command, say the phrase and command together or say the phrase alone and then the command.
The dictation filter discards noise markers and fabricated subtitles. An empty chunk
doesn't take the place of the command.

Only when the phrase arrives alone, the listener appends chunks that start less than one second
after the last accepted speech to the first command chunk. If it detects the phrase again with
another command during capture, the new command replaces the previous one. It joins chunks
that start within ten seconds of the first command chunk's start. If a chunk crosses that limit,
the listener keeps the entire chunk and stops joining.

The queue reserves the chunk Whisper will evaluate even if more chunks arrive before
transcription starts. Only subsequent chunks count toward the limit of 20 seconds of PCM and
32 pending chunks. If the phrase doesn't match, the search continues with the two most recent
chunks. If the queue overflows before confirming the phrase, Whisper discards pending audio,
including the current chunk. It immediately delivers any command that accompanies the phrase.
If the phrase arrives alone, it opens a three-second window with an empty queue. If you're still
speaking, it waits for a five-block pause before accepting a new command. An overflow while waiting
for or capturing the command immediately releases the microphone and ends listening with
`SpeechError.Failed`.

If you cancel listening during inference, the microphone becomes available without waiting
for the native call to finish.

The final text may include the configured greeting and name to identify the command.
For example, if the recognizer hears “Luma” and then “Open the list”, the final text may read
“Hey Luma Open the list”. The audio in `AwaitingCommand` keeps the original wake word chunk.
The audio in `WakeWordMatch` adds the chunks that contribute the command, without synthesizing
the greeting or filling the gaps between chunks.

If the initial wait expires without a command, the detector delivers `command = null`.
It discards chunks before detection that don't contain the phrase without delivering their
text to the app.

A failure during inference on a chunk or while writing its temporary WAV file allows listening
to continue. Three consecutive chunk failures or another Whisper error end listening
and report an error.
