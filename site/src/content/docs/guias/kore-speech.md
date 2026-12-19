---
title: Dictado y modo voz
description: Captura texto y frases por turno en Android, iOS, Desktop y Web.
---

Agrega `kore-speech` a `commonMain.dependencies` o a `dependencies` en una app JVM.
Usa la misma versión que el resto de Kore.

Configura el [acceso a GitHub Packages](/kore/referencia/versiones/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-speech:0.2.0")
```

Usa `KoreSpeech.recognizer()` en Web JS y Wasm. En Android, iOS y Desktop, inyecta un
`SpeechRecognizer` de la plataforma. Para usar Whisper, añade la siguiente dependencia solo
en los source sets de esas plataformas.

```kotlin
implementation("com.keltam.kore:kore-speech-whisper:0.2.0")
```

| Plataforma | Motor, instalación y permisos |
|---|---|
| Android | Whisper requiere minSdk 26. Crea `KoreSpeechWhisper.recognizer(context)`. El manifest del backend declara `RECORD_AUDIO`. Crea `AndroidMicrophonePermission(activity)` en `onCreate` y llama a `request()` desde una acción del usuario antes de escuchar. |
| iOS | Crea `KoreSpeechWhisper.recognizer()`. Añade `NSMicrophoneUsageDescription` al `Info.plist` de la app y solicita acceso con `IosMicrophonePermission.request()` antes de escuchar. |
| Desktop | Usa JVM 21 con Whisper y crea `KoreSpeechWhisper.recognizer()`. El backend admite macOS con Apple Silicon, Windows x64 y Linux x64. Al empaquetar en macOS, incluye `NSMicrophoneUsageDescription` y habilita `com.apple.security.device.audio-input` si usas App Sandbox. Comprueba el acceso al micrófono en el sistema. |
| Web JS y Wasm | `KoreSpeech.recognizer()` detecta `SpeechRecognition` o `webkitSpeechRecognition`. Sirve la app en un contexto seguro y comienza desde un gesto del usuario. El navegador gestiona el permiso y puede usar un servicio remoto para reconocer la voz. |

Inicia la escucha en Android e iOS cuando `request()` devuelva `true`.
El módulo base mantiene Android 24 y JVM 17. Conserva la entrada de texto cuando el motor
no esté disponible o se deniegue el permiso.

## Preparar Whisper

Conserva una instancia del reconocedor por app. El audio se procesa localmente. La primera
sesión puede descargar el modelo. Observa `SpeechEvent.Preparing` para informar el progreso
o llama a `prepare { progress -> … }` al habilitar voz. El backend comprueba el tamaño y SHA-256
del modelo y reutiliza la caché válida. `WhisperConfig` permite elegir el modelo y su caché.
La descarga, la verificación y la carga nativa forman una sola tarea compartida. Cancelar la
escucha libera el micrófono aunque la carga siga en curso. `cancelPreparation()` cancela la
tarea para todos los que la esperan. Si la carga nativa ya empezó, la cancelación de la tarea
espera a que termine esa llamada.

## Dictar y recoger frases

Usa una etiqueta BCP 47 como `es-PE` al iniciar una sesión. Web recibe la etiqueta completa y
Whisper toma el idioma base. Los controladores se ejecutan en el ámbito de la UI y se llaman
desde el mismo contexto serializado que procesa sus actualizaciones.

```kotlin
val dictation = DictationController(
    speechRecognizer = recognizer,
    scope = scope,
    currentText = { text },
    onUpdate = { update -> update.text?.let { text = it } },
)
// Desde el botón de dictado:
dictation.start("es-PE")
```

Cuando el usuario teclee durante el dictado, actualiza el texto y llama a `onUserTyped()`.
Usa `stop()` para pedir el resultado final y `cancel()` para cancelar la sesión.

```kotlin
val voiceMode = VoiceModeController(
    speechRecognizer = recognizer,
    scope = scope,
    onUpdate = { update -> update.utterance?.let { onPhrase(it) } },
)
// Desde el botón de modo voz:
voiceMode.start("es-PE")
```

`VoiceModeController` entrega frases al detectar silencio. Ajusta el criterio con
`VoiceSilence`. La app decide qué hacer con cada frase y puede usar `pause()` y `resume()`
mientras atiende un turno. Detén la captura al salir de la UI. Mantén una sola sesión sobre
el reconocedor. Si consumes `SpeechRecognizer.listen()` directamente, recoge sus eventos y
cancela la colección para liberar la captura.

Si el motor reconoce voz baja sin superar el umbral de nivel, el primer parcial inicia
la espera de silencio y el límite de duración de la frase. Con niveles y parciales por
tramos, las transcripciones tardías no prolongan esa espera.

El primer `Transcribing` inicia el plazo para recibir el resultado final. Si el motor vuelve
a `Listening` y el modo voz pide la parada por silencio, dispone de un `finalTimeout`
completo desde esa petición. En dictado, pedir la parada después de `Transcribing`
conserva el plazo que ya estaba en curso.

Cuando el motor adjunta audio, `DictationUpdate.audio` y `VoiceModeUpdate.audio` entregan
el PCM del evento. El modo voz publica el audio nuevo aunque se repita el texto, sin
reiniciar la pausa. `SpeechAudio.size` indica el número de muestras mono de 16 bits,
`sampleRate` la frecuencia en Hz y `toShortArray()` devuelve una copia. En dictado,
Whisper entrega la última ventana transcrita de hasta 30 segundos.

Para reunir estas acciones con la conversación y las confirmaciones, consulta la
[guía del chat](/kore/guias/kore-agent-ui/).

## Palabra de activación

Configura el saludo, el nombre, sus variantes y las frases que valen por sí solas.
El saludo y el nombre pueden tener varias palabras.
Por defecto, el nombre solo activa si es todo lo que se dijo. Con el saludo seguido del
nombre, la orden es el texto que sigue a la frase.

En Android, iOS y Desktop, usa `KoreSpeechWhisper.wakeWordRecognizer()` para una app que
solo usa activación. En Android, pasa el `context`. Si la app también usa dictado, crea
la escucha desde su instancia de `WhisperSpeechRecognizer` para compartir la preparación
del modelo. En Web JS y Wasm, `KoreSpeech.wakeWordRecognizer().checkAvailability()`
indica que la activación no está disponible.

```kotlin
val wakeWord = WakeWord(
    greeting = "Oye",
    name = "Luma",
    greetings = setOf("Hola"),
    nameVariants = setOf("Louna"),
    wholePhrases = setOf("Luma"),
)
val activation = dictationRecognizer.wakeWordRecognizer()
val detector = WakeWordDetector(activation, wakeWord, scope) { match ->
    // «Oye Luma, abre la lista» entrega «abre la lista».
    match.command?.let { onCommand(it) }
}

// Tras comprobar la disponibilidad y obtener permiso de micrófono:
detector.start("es-PE")
```

Observa `detector.state` para mostrar el estado de la escucha o su error. Si la frase
llega sola, el detector pasa a `AwaitingCommand` al abrir la espera. La app puede silenciar
su propia voz y mantener activa la escucha. Si la frase y la orden llegan en el mismo tramo,
el detector pasa de `Listening` a `Off` directamente.

El detector libera el micrófono y pasa a `Off` antes de llamar a `onDetected`, también cuando
vence la espera sin orden. Llama de nuevo a `start()` para retomar la escucha y a `stop()`
al salir de la UI o antes de abrir el dictado o el modo voz.

Whisper mide el nivel del micrófono y prepara el modelo con el primer tramo de voz.
Si aún no está en caché, la preparación descarga el archivo del modelo. La activación
transcribe cada tramo en el dispositivo sin pasar la frase como pista. Si el mismo tramo
contiene la frase y la orden, la entrega enseguida. Si solo detecta la frase, espera hasta
tres segundos a que empiece la orden. Repetir la frase sola reinicia esa espera una vez.
Para una orden larga, di la frase y la orden de corrido o di la frase sola y luego la orden.
El filtro del dictado descarta las marcas de ruido y los subtítulos inventados. Un tramo
que queda vacío no ocupa el lugar de la orden.

Solo cuando la frase llega sola, la escucha añade al primer tramo de la orden los tramos que empiezan a menos
de un segundo de la última voz aceptada. Si vuelve a detectar la frase con otra orden
durante esa captura, la nueva orden reemplaza a la anterior. La unión admite tramos
que empiezan en los primeros diez segundos desde el inicio del primer tramo de la orden.
Si un tramo cruza ese límite, se conserva entero y cierra la unión.

La cola reserva el tramo que Whisper va a evaluar, aunque lleguen más tramos antes de
que empiece a transcribirlo. Solo los tramos siguientes cuentan para el límite de
20 segundos de PCM y 32 tramos pendientes. Si la frase no coincide, la búsqueda continúa
con los dos tramos más recientes. Si la cola se desborda antes de confirmar la frase,
Whisper descarta el audio pendiente, incluido el tramo en curso. Entrega enseguida la orden
que viene con la frase. Si la frase llega sola, abre una ventana de tres segundos con la cola
vacía. Si todavía hablas, espera una pausa de cinco bloques antes de aceptar una orden nueva.
Un desborde durante la espera o la captura de la orden libera el micrófono de inmediato
y termina la escucha con `SpeechError.Failed`.

Cada motor prepara el modelo antes de pedir turno en la cola nativa compartida.
La activación espera hasta diez segundos
para obtener el turno de inferencia de cada tramo. Si vence el plazo, libera el micrófono y
termina con `SpeechError.Failed`. El plazo no limita la preparación del modelo ni la duración
de la inferencia. El dictado y las grabaciones esperan su turno sin límite. Si cancelas la
escucha durante una inferencia, el micrófono queda libre y la inferencia conserva el turno
hasta que termina.

El texto final puede incluir el saludo y el nombre configurados para identificar la orden.
Por ejemplo, si se oye «Luma» y luego «Abre la lista», el final puede decir «Oye Luma
Abre la lista». El audio de `AwaitingCommand` conserva el tramo original de activación.
El de `WakeWordMatch` añade los tramos que aportan la orden, sin sintetizar el saludo
ni rellenar los huecos entre tramos.

Si vence la espera inicial sin una orden, la activación entrega `command = null`.
Los tramos anteriores a la detección que no contienen la frase se descartan sin entregar
su texto a la app.

Un fallo de inferencia de un tramo o de escritura de su WAV temporal permite seguir
escuchando. Tres fallos de tramo seguidos u otro error de Whisper cierran la escucha
y entregan un error.
