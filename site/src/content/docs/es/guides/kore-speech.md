---
title: Dictado y modo voz
description: Permite que el usuario dicte texto y hable por turnos en Android, iOS, Desktop y Web.
---

Agrega `kore-speech` a `commonMain.dependencies` o a `dependencies` en una app JVM.
Usa la misma versión que el resto de Kore.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-speech:0.3.1")
```

Usa `KoreSpeech.recognizer()` en Web JS y Wasm. En Android, iOS y Desktop, inyecta un
`SpeechRecognizer` de la plataforma. Para usar Whisper, añade la siguiente dependencia solo
en los conjuntos de fuentes de esas plataformas.

```kotlin
implementation("com.keltam.kore:kore-speech-whisper:0.3.1")
```

| Plataforma | Motor, instalación y permisos |
|---|---|
| Android | Whisper requiere minSdk 26. Crea `KoreSpeechWhisper.recognizer(context = context)`. El manifiesto del módulo declara `RECORD_AUDIO`. Crea `AndroidMicrophonePermission(activity = activity)` en `onCreate` y llama a `request()` desde una acción del usuario antes de escuchar. |
| iOS | Crea `KoreSpeechWhisper.recognizer()`. Añade `NSMicrophoneUsageDescription` al `Info.plist` de la app y solicita acceso con `IosMicrophonePermission.request()` antes de escuchar. |
| Desktop | Usa JVM 21 con Whisper y crea `KoreSpeechWhisper.recognizer()`. El backend admite macOS con Apple Silicon, Windows x64 y Linux x64. Al empaquetar en macOS, incluye `NSMicrophoneUsageDescription` y habilita `com.apple.security.device.audio-input` si usas App Sandbox. Comprueba el acceso al micrófono en el sistema. |
| Web JS y Wasm | `KoreSpeech.recognizer()` detecta `SpeechRecognition` o `webkitSpeechRecognition`. Sirve la app en un contexto seguro y inicia el reconocimiento cuando el usuario pulse un control. El navegador gestiona el permiso y puede usar un servicio remoto para reconocer la voz. |

En Android e iOS, empieza a escuchar solo si `request()` devuelve `true`. El módulo base admite
Android 24 y JVM 17. Permite que el usuario escriba si el motor no está disponible o si deniega
el permiso.

## Preparar Whisper

Usa una sola instancia del reconocedor por app. Whisper procesa el audio en el dispositivo y puede
descargar el modelo durante la primera sesión. Para mostrar el progreso, observa `SpeechEvent.Preparing`
o llama a `prepare { progress -> … }` cuando el usuario active la voz. Whisper comprueba el tamaño y
el hash SHA-256 del archivo antes de reutilizar el modelo en caché. Para cambiar los valores
predeterminados de la plataforma, configura `model` y `cacheDirectory` en `WhisperConfig`. Elige un
directorio privado donde la app pueda escribir.

Las sesiones comparten la tarea que descarga, verifica y carga el modelo. Si cancelas la escucha,
el micrófono queda libre mientras continúa la preparación. `cancelPreparation()` cancela la tarea
para todos los que la esperan. Si la carga nativa está en curso, la cancelación espera a que termine
esa llamada.

## Dictar y recoger frases

Usa una etiqueta BCP 47 como `es-PE` al iniciar una sesión. Web recibe la etiqueta completa y
Whisper usa solo el idioma base. Ejecuta los controladores en el ámbito de la interfaz y llama a sus
métodos desde el mismo contexto que procesa las actualizaciones en serie.

```kotlin
val dictation = DictationController(
    speechRecognizer = recognizer,
    scope = scope,
    currentText = { text },
    onUpdate = { update -> update.text?.let { text = it } },
)
// Desde el botón de dictado:
dictation.start(languageTag = "es-PE")
```

Si el usuario escribe durante el dictado, actualiza el texto y llama a `onUserTyped()`.
Usa `stop()` para pedir el resultado final y `cancel()` para cancelar la sesión.

```kotlin
val voiceMode = VoiceModeController(
    speechRecognizer = recognizer,
    scope = scope,
    onUpdate = { update -> update.utterance?.let { onPhrase(it) } },
)
// Desde el botón de modo voz:
voiceMode.start(languageTag = "es-PE")
```

`VoiceModeController` detecta el silencio y entrega una frase por turno a partir de los resultados
finales. Ajusta la detección del silencio con `VoiceSilence`. Después de entregar la frase, el
controlador queda en pausa. Llama a `resume()` cuando la app esté lista para el siguiente turno.
También puedes pausar la escucha con `pause()`. Llama a `stop()` al salir de la interfaz.

Mantén una sola sesión activa por reconocedor. Si usas `SpeechRecognizer.listen(languageTag = "es-PE")`
directamente, cada vez que empieces a observar el flujo se abrirá una sesión. Si reemplazas una sesión,
la que estaba activa termina con `SpeechError.Replaced`. Cancela la suscripción para liberar el micrófono.

Si el motor reconoce una voz que no supera el umbral de volumen, el primer resultado parcial inicia
tanto la cuenta del silencio como la de la duración máxima de la frase. Si el motor informa del nivel
de audio y entrega resultados parciales por tramos, las transcripciones tardías no prolongan la espera.

El primer evento `Transcribing` inicia el plazo para recibir el resultado final. Si el motor vuelve
a `Listening` y el modo voz pide detener la captura por silencio, el plazo `finalTimeout` vuelve a
contar desde esa solicitud. En el dictado, si llamas a `stop()` después de `Transcribing`, el plazo
sigue corriendo sin reiniciarse.

Si el motor incluye audio, `DictationUpdate.audio` y `VoiceModeUpdate.audio` contienen las muestras
PCM del evento. Si el texto se repite pero cambia el audio, el modo voz publica el audio sin reiniciar
el temporizador de silencio. `SpeechAudio.size` indica cuántas muestras mono de 16 bits hay,
`sampleRate` indica la frecuencia en Hz y `toShortArray()` devuelve una copia. En el dictado, Whisper
solo incluye audio en el resultado final. El audio corresponde a la última ventana transcrita y dura como máximo 30 segundos.

Para integrar el dictado y el modo voz con la conversación y las confirmaciones, consulta la
[guía del chat](/kore/es/guides/kore-agent-ui/).

## Palabra de activación

En `WakeWord`, define el saludo (`greeting`) y el nombre (`name`). Ambos pueden tener varias palabras.
Agrega variantes en `greetings` y `nameVariants`. Cuando el reconocedor detecta el saludo seguido del
nombre, interpreta el texto que sigue como una orden. Las frases de `wholePhrases` deben coincidir con
toda la transcripción. Por defecto, ese conjunto solo incluye el nombre configurado.

Si solo necesitas detectar la palabra de activación, usa `KoreSpeechWhisper.wakeWordRecognizer(context = context)`
en Android y `KoreSpeechWhisper.wakeWordRecognizer()` en iOS y Desktop. Si tu app también admite dictado,
llama a `wakeWordRecognizer()` en la misma instancia de `WhisperSpeechRecognizer` (`dictationRecognizer`
en el ejemplo). Así compartes la preparación del modelo. En Web JS y Wasm,
`KoreSpeech.wakeWordRecognizer().checkAvailability()` indica que la detección no está disponible.

```kotlin
val wakeWord = WakeWord(
    greeting = "Oye",
    name = "Luma",
    greetings = setOf(element = "Hola"),
    nameVariants = setOf(element = "Louna"),
    wholePhrases = setOf(element = "Luma"),
)
val activation = dictationRecognizer.wakeWordRecognizer()
val detector = WakeWordDetector(
    recognizer = activation,
    wakeWord = wakeWord,
    scope = scope,
) { match ->
    // «Oye Luma, abre la lista» entrega «abre la lista».
    match.command?.let { onCommand(it) }
}

// Tras comprobar la disponibilidad y obtener permiso de micrófono:
detector.start(languageTag = "es-PE")
```

Observa `detector.state` para mostrar el estado de la escucha o informar de un error. Si el usuario
dice solo la frase de activación, el detector pasa a `AwaitingCommand` mientras espera la orden. La app
puede silenciar su propia voz y seguir escuchando. Si la frase y la orden llegan en el mismo tramo,
el detector pasa directamente de `Listening` a `Off`.

El detector libera el micrófono y pasa a `Off` antes de llamar a `onDetected`, también cuando
vence la espera sin orden. Llama de nuevo a `start()` para retomar la escucha y a `stop()`
al salir de la UI o antes de abrir el dictado o el modo voz.

Whisper mide el nivel del micrófono y prepara el modelo al recibir el primer tramo de voz. Si el
modelo no está en caché, lo descarga. Luego transcribe cada tramo en el dispositivo sin usar la frase
de activación como pista. Si la frase y la orden llegan juntas, entrega la orden de inmediato. Si
solo detecta la frase, espera hasta tres segundos a que empiece la orden. Repetir la frase sola
reinicia la espera una sola vez.

Para dar una orden larga, di la frase y la orden de corrido o di primero la frase y luego la orden.
El filtro de dictado descarta las marcas de ruido y los subtítulos inventados. Si el tramo queda vacío,
Whisper sigue esperando la orden.

Si dices la frase de activación por separado, Whisper puede unir varios tramos de voz en una sola orden.
Cada tramo adicional debe empezar menos de un segundo después de la última señal de voz aceptada y
menos de diez segundos después del inicio del primer tramo de la orden. Si un tramo cruza el límite
de diez segundos, Whisper lo conserva completo y deja de unir tramos. Si repites la frase de activación
con otra orden durante la captura, esa orden reemplaza a la anterior.

Whisper reserva el tramo donde buscará la frase de activación, aunque llegue más audio antes de que
empiece a transcribirlo. Solo los tramos siguientes cuentan para los límites de la cola, que admite
hasta 20 segundos de audio PCM y 32 tramos pendientes. Si no detecta la frase, Whisper conserva los
dos tramos pendientes más recientes y sigue buscando.

Si la cola se desborda y luego Whisper confirma la frase de activación, descarta el audio pendiente,
incluido el tramo que está grabando. Si el tramo que acaba de confirmar incluye una orden, la entrega
de inmediato. Si solo contiene la frase, Whisper vacía la cola y espera hasta tres segundos a que empiece la orden. Si sigues hablando, espera cinco bloques de silencio para aceptar una orden. Si la cola
se desborda mientras Whisper espera o graba la orden, libera el micrófono de inmediato y termina la
sesión con `SpeechError.Failed`.

Si cancelas la escucha durante una inferencia, el micrófono queda libre sin esperar
a que termine la llamada nativa.

El texto final puede incluir el saludo y el nombre configurados para identificar la orden.
Por ejemplo, si se oye «Luma» y luego «Abre la lista», la transcripción final puede ser «Oye Luma
Abre la lista». El audio de `AwaitingCommand` conserva el tramo original de activación.
El de `WakeWordMatch` añade los tramos que aportan la orden, sin sintetizar el saludo
ni rellenar los huecos entre tramos.

Si vence el plazo inicial sin que llegue una orden, el detector devuelve `command = null`.
Whisper descarta los tramos anteriores a la activación que no contienen la frase y omite su texto
al enviar los resultados a la app.

Whisper sigue escuchando si falla la transcripción de un tramo o la escritura del archivo WAV temporal.
Si fallan tres tramos consecutivos o se produce otro error de Whisper, detiene la escucha e informa
del error.
