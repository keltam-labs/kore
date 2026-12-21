---
title: Chat del agente
description: Configura el chat de Kore con componentes configurables o con tu propia interfaz.
---

En proyectos multiplataforma para Android, iOS, Desktop y Web, agrega `kore-agent-ui` a
`commonMain.dependencies`. En una app de escritorio para JVM, usa el bloque `dependencies` del módulo.
Usa la misma versión que en el resto de Kore.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent-ui:0.2.0")
```

El chat necesita un `LlmClient` y el `KoreDriver` del ámbito de navegación de tu app. Registra el cliente
en un módulo de Koin y pasa el módulo a `startKore`. Kore detecta el módulo del chat y registra su modelo
de vista. Si KSP no encuentra el driver en su classpath, agrega `kore-driver` como dependencia directa
de la app. Consulta la [guía del agente](/kore/es/guides/agent/) para elegir el cliente y conectar tu backend.

```kotlin
val chatDependencies = module {
    single<LlmClient> { client }
    single { AgentChatConfig(voiceLanguageTag = "es-PE") }
}
startKore { modules(modules = chatDependencies) }
```

Si inicias Koin de forma manual, carga `AgentChatKore().koinModule` junto con los módulos del cliente
y del driver. Si también cargas `koreModules`, usa
`kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` para registrar el chat una sola vez.

## Montar el chat

Coloca `AgentChat` junto a `KoreNavHost` en un contenedor con dimensiones limitadas. Mantenlo fuera
de las entradas de navegación para que la sesión se conserve al cambiar de destino. El chat es un
composable y no figura en el catálogo de pantallas del driver.

Si `LocalViewModelStoreOwner` proporciona un propietario, la sesión dura hasta que se vacía su
`ViewModelStore`. Sin un propietario externo, la sesión termina cuando el chat sale de la composición.

```kotlin
Box(modifier = Modifier.fillMaxSize()) {
    KoreNavHost(start = NotesRoute)
    AgentChat(
        mode = AgentChatMode.Bubble,
        config = AgentChatConfig(voiceEnabled = false),
    )
}
```

- `Bubble` muestra un botón flotante que se ajusta al borde al arrastrarlo. Puedes minimizarlo a una
  pestaña o expandirlo. Si el botón o la pestaña tienen el foco, usa Alt y las flechas para mover la burbuja.
- `Panel` muestra la conversación en un panel lateral sobre el contenedor.
- `Embedded` ocupa el espacio que le asignes. Limita su altura, por ejemplo con
  `Modifier.heightIn(max = 480.dp)` dentro de un contenedor desplazable.

Al crear la sesión, el ViewModel usa la configuración que pasas a `AgentChat` en `config`.
Esta reemplaza la de Koin. Por eso el ejemplo desactiva la voz y usa la etiqueta de idioma predeterminada,
`en`. Si omites `config`, el ViewModel usa la configuración de Koin o, si no hay ninguna, los valores
predeterminados. Con `AgentChatConfig` puedes ajustar `systemPrompt`, `approvalPolicy` y las siguientes opciones.

| Opción | Valor predeterminado |
|---|---|
| `maxSteps` | 10 pasos por turno. |
| `voiceEnabled` | `true`. Los controles requieren un reconocedor disponible. |
| `voiceLanguageTag` | `en` (etiqueta BCP 47). |
| `voiceFinalTimeout` | Con `null`, el plazo para recibir el resultado final depende de la frecuencia de los resultados parciales, tanto en dictado como en modo voz. Son 5 segundos si llegan con frecuencia (`Live`, como en Web) y 60 si llegan por tramos (`Chunked`, como en Whisper). |

## Personalizar la interfaz

Pasa `AgentChatStyle` para configurar colores, tipografía, formas y espaciados, y
`AgentChatStrings` para los textos visibles y de accesibilidad. Para personalizar partes del chat, obtén el ViewModel
`AgentChatViewModel` con `agentChatViewModel(owner = rememberAgentChatOwner())`. Observa `uiStateFlow`
y pasa `state = state` y `onIntent = model::execUiIntent` a `AgentChatScaffold`. Puedes reemplazar
los bloques `header`, `messages`, `userMessage`, `assistantMessage`, `toolCall`, `approval`, `input` y
`empty`, y reutilizar los componentes públicos de `AgentChatDefaults`.

Si creas toda la interfaz, usa `items` para los mensajes y los pasos, `input` para el borrador,
`running` y `thinking` para el progreso, y `error` para los fallos. Envía `UpdateInput`, `Send`,
`Cancel` o `Clear` al ViewModel con `execUiIntent`. `Clear` detiene la escucha, cancela el turno
en curso e inicia otra sesión.

## Confirmar herramientas

La política predeterminada permite `kore_screen`, `kore_route`, `kore_history` y `kore_spec`.
El despacho, la navegación y las demás herramientas esperan confirmación. La tarjeta muestra
la descripción del intent y sus argumentos, o la ruta de destino y sus argumentos.
Si creas tu propia interfaz, puedes mostrar el mismo texto con `AgentChatApproval.description`.
Configura `AgentChatApprovalPolicy` en la app para elegir qué llamadas requieren confirmación.
El driver mantiene sus exclusiones y filtros y comprueba cuál es la pantalla activa.

Si cambia la instancia de pantalla mientras esperas la aprobación, `kore_dispatch` puede devolver
`stale`. El ID `screen` de la herramienta identifica la instancia que devuelve `KoreDriver.screens()`
en `KoreDriverScreen.Visible.screen`. También puede aparecer `stale` o `unavailable` si se cancela
el ViewModel después de iniciar el turno. Comprueba el resultado antes de reintentar.

En tu interfaz, muestra `pendingApproval.description` y envía
`AgentChatUiIntent.Approve(id = request.id)` o `AgentChatUiIntent.Reject(id = request.id)` con el ID
de esa solicitud. El agente recibe el rechazo. Para que `kore_screen` publique el estado
de una pantalla que controla el driver, marca su `UiState` como `@Serializable` y controla qué campos
expones al cliente del modelo.

## Habilitar voz

En Web, el chat usa el reconocedor del navegador por defecto. En Android, iOS o Desktop,
registra un `SpeechRecognizer` en Koin con el backend de tu plataforma. La voz viene
habilitada y puedes cambiar su idioma con `voiceLanguageTag`.

En Android e iOS, pide permiso para usar el micrófono antes de iniciar Whisper desde el chat. Puedes
hacerlo desde un control de la app o reemplazar el bloque `input` de `AgentChatScaffold` para interceptar
`StartDictation` y `EnableVoiceMode`. Envía el intent de inicio solo si `request()` devuelve `true`.

- **Android.** Comprueba que el manifiesto combinado incluya `android.permission.RECORD_AUDIO`.
  Crea `AndroidMicrophonePermission(activity = activity)` en `onCreate` y llama a `request()` desde un gesto del usuario.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en `Info.plist` y llama a `IosMicrophonePermission.request()`.

Con Whisper, si se intenta escuchar sin permiso, el motor devuelve `SpeechError.PermissionDenied`.
Los controles integrados muestran el aviso y permiten seguir escribiendo. Consulta la
[guía de instalación y permisos de voz](/kore/es/guides/kore-speech/).

El dictado agrega texto que puedes editar en el borrador. En modo voz, el chat envía la frase al detectar
silencio y deja de escuchar durante el turno o mientras espera una confirmación. Si el modo sigue activo,
vuelve a escuchar al terminar. Usa los controles del chat para confirmar o rechazar las llamadas. Permite
que el usuario escriba cuando no pueda usar el micrófono.

Si creas tus propios controles, observa `state.voice` y envía estos `AgentChatUiIntent` con
`execUiIntent`.

- **Dictado.** `StartDictation` inicia el dictado, `StopDictation` pide el resultado final y
  `CancelDictation` cancela el dictado activo. Si solo está activo el modo voz, `CancelDictation`
  conserva el texto parcial y el chat sigue escuchando.
- **Modo voz.** `EnableVoiceMode` activa la escucha por turnos y `DisableVoiceMode` la desactiva.
- **Al ocultar la UI.** `StopListening` cierra la captura y conserva la conversación mientras se conserve el ViewModel.
