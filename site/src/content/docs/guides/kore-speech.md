---
title: Dictation and voice mode
description: Let users dictate text and speak one turn at a time on Android, iOS, Desktop and Web.
---

Add `kore-speech` to `commonMain.dependencies` or to `dependencies` in a JVM app.
Use the same version as the rest of Kore.

Configure [GitHub Packages access](/kore/reference/versions/#resolve-from-github-packages).

```kotlin
implementation("com.keltam.kore:kore-speech:0.3.0")
```

Use `KoreSpeech.recognizer()` on Web JS and Wasm. On Android, iOS and Desktop, inject a
platform `SpeechRecognizer`. To use Whisper, add the following dependency only to the
source sets for those platforms.

```kotlin
implementation("com.keltam.kore:kore-speech-whisper:0.3.0")
```

| Platform | Engine, installation and permissions |
|---|---|
| Android | Whisper requires minSdk 26. Create `KoreSpeechWhisper.recognizer(context = context)`. The backend manifest declares `RECORD_AUDIO`. Create `AndroidMicrophonePermission(activity = activity)` in `onCreate` and call `request()` from a user action before listening. |
| iOS | Create `KoreSpeechWhisper.recognizer()`. Add `NSMicrophoneUsageDescription` to the app's `Info.plist` and request access with `IosMicrophonePermission.request()` before listening. |
| Desktop | Use JVM 21 with Whisper and create `KoreSpeechWhisper.recognizer()`. The backend supports macOS on Apple Silicon, Windows x64 and Linux x64. When packaging on macOS, include `NSMicrophoneUsageDescription` and enable `com.apple.security.device.audio-input` if you use App Sandbox. Check microphone access in system settings. |
| Web JS and Wasm | `KoreSpeech.recognizer()` detects `SpeechRecognition` or `webkitSpeechRecognition`. Serve the app in a secure context and start from a user gesture. The browser manages permission and may use a remote speech recognition service. |

On Android and iOS, start listening when `request()` returns `true`.
The base module supports Android 24 and JVM 17. Keep text input available when the engine
is unavailable or the user denies permission.

## Prepare Whisper

Reuse one recognizer per app. Whisper processes audio on the device and may download the model
on first use. To show progress, observe `SpeechEvent.Preparing` or call `prepare { progress -> … }`
when the user enables voice. Whisper checks the file size and SHA-256 digest before reusing a cached
model. Set `model` and `cacheDirectory` in `WhisperConfig` to override the platform defaults. Choose
a private directory the app can write to.

All sessions share the task that downloads, verifies and loads the model. Canceling a listening
session releases the microphone while preparation continues. `cancelPreparation()` cancels the task
for everyone waiting for it. If the native load has started, cancellation waits for that call to finish.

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

`VoiceModeController` detects silence and delivers one phrase per turn using only final results.
Adjust silence detection with `VoiceSilence`. After delivering a phrase, the controller pauses.
Call `resume()` when the app is ready for the next turn. You can also call `pause()` yourself.
Call `stop()` when you leave the UI.

Keep one active session per recognizer. If you use `SpeechRecognizer.listen(languageTag = "en-US")`
directly, each collection starts a session. Replacing a session ends it with `SpeechError.Replaced`.
Cancel collection to release the microphone.

If the engine recognizes quiet speech below the level threshold, the first partial result starts
the silence timer and the phrase duration limit. With level readings and partial results in
chunks, late transcripts don't extend that wait.

The first `Transcribing` starts the timeout for receiving the final result. If the engine returns
to `Listening` and voice mode requests a stop due to silence, it gets a full `finalTimeout`
from that request. In dictation, requesting a stop after `Transcribing` keeps the timeout
already in progress.

When the engine supplies audio, `DictationUpdate.audio` and `VoiceModeUpdate.audio` carry the PCM
samples. If the transcript repeats with different audio, voice mode publishes the audio without
resetting the silence timer. `SpeechAudio.size` counts 16-bit mono samples, `sampleRate` gives the
frequency in Hz and `toShortArray()` returns a copy. For dictation, Whisper includes audio only in
the final result, covering the last transcribed window of up to 30 seconds.

To combine these actions with the conversation and confirmations, see the
[chat guide](/kore/guides/kore-agent-ui/).

## Wake word

Set `greeting` and `name` in `WakeWord`. Both can contain several words. Add alternatives in
`greetings` and `nameVariants`. When the recognizer hears a greeting followed by a name, it treats
the remaining text as the command. Entries in `wholePhrases` must match the entire transcript.
By default, that set contains just the configured name.

For wake word detection alone, use `KoreSpeechWhisper.wakeWordRecognizer(context = context)` on
Android or `KoreSpeechWhisper.wakeWordRecognizer()` on iOS and Desktop. If your app also supports
dictation, call `wakeWordRecognizer()` on the same `WhisperSpeechRecognizer` (`dictationRecognizer`
below) to share model preparation. On Web JS and Wasm, `KoreSpeech.wakeWordRecognizer().checkAvailability()`
reports that wake word detection is unavailable.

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

If the wake phrase arrives on its own, Whisper can combine several chunks into one command. Each
additional chunk must start less than a second after the last accepted speech and less than ten
seconds after the first command chunk began. Whisper keeps a chunk that crosses the ten-second limit
in full, then stops. If the wake phrase repeats with a different command during capture, that command
replaces the previous one.

Whisper reserves the chunk it will check for the wake phrase, even if more audio arrives before
transcription starts. Only later chunks count toward the queue limits of 20 seconds of PCM and
32 pending chunks. If the candidate doesn’t match, Whisper keeps the two most recent pending chunks
and continues searching.

If the queue overflows and Whisper then confirms the wake phrase, it discards pending audio,
including the chunk still being recorded. A command in the confirmed chunk still goes through
immediately. For a wake phrase alone, Whisper starts a three-second wait with an empty queue.
If you’re still speaking, it waits for five quiet blocks before accepting a command. If the queue
overflows while Whisper is waiting for or recording the command, it releases the microphone
immediately and ends the session with `SpeechError.Failed`.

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

Whisper keeps listening if it can’t transcribe a chunk or write its temporary WAV file. It stops
and reports an error after three consecutive chunk failures or any other Whisper error.
