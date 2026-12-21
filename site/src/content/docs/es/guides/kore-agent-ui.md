---
title: Chat del agente
description: Monta el chat de Kore con componentes configurables o con tu propia interfaz.
---

Agrega `kore-agent-ui` a la app. En Android, iOS, Desktop y Web puedes ponerlo en
`commonMain.dependencies`. En una app Desktop JVM, usa el bloque `dependencies` del módulo.
Alinea la versión con la del resto de Kore.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent-ui:0.2.0")
```

La app aporta un `LlmClient` y el `KoreDriver` de su navegación. Registra el cliente en Koin
y pásalo en un módulo a `startKore`. El plugin de Kore descubre el módulo del chat y registra
su ViewModel. Si KSP no tiene el driver en su classpath, añade `kore-driver` como dependencia
directa de la app. Consulta la [guía del agente](/kore/es/guides/agent/) para elegir el cliente y conectar
tu backend.

```kotlin
val chatDependencies = module {
    single<LlmClient> { client }
    single { AgentChatConfig(voiceLanguageTag = "es-PE") }
}
startKore { modules(modules = chatDependencies) }
```

En un arranque manual de Koin, carga `AgentChatKore().koinModule` junto con los módulos del cliente
y del driver. Si también cargas `koreModules`, usa
`kore { exclude("com.keltam.kore.agent.ui.AgentChatKore") }` para registrar el chat una sola vez.

## Montar el chat

Dentro de un contenedor acotado, dibuja el chat junto a `KoreNavHost`, fuera de las entradas de
navegación. Así la sesión se conserva cuando cambia el destino. El chat se monta como un composable
y queda fuera del catálogo de pantallas del driver.

Con `LocalViewModelStoreOwner`, el chat vive hasta que se limpie el store de ese dueño. Sin dueño externo, vive hasta que sale de la composición.

```kotlin
Box(modifier = Modifier.fillMaxSize()) {
    KoreNavHost(start = NotesRoute)
    AgentChat(
        mode = AgentChatMode.Bubble,
        config = AgentChatConfig(voiceEnabled = false),
    )
}
```

- `Bubble` dibuja un lanzador arrastrable que se ancla al borde y puede minimizarse a pestaña o
  expandirse. Con el foco en el lanzador o la pestaña, Alt+flechas mueve la burbuja.
- `Panel` dibuja la conversación al costado sobre el contenedor.
- `Embedded` ocupa el espacio asignado. Dale un alto acotado, por ejemplo con
  `Modifier.heightIn(max = 480.dp)` dentro de un padre desplazable.

El ViewModel toma la configuración explícita de `AgentChat` al crear la sesión. Si la omites,
usa la registrada en Koin o los valores predeterminados. `AgentChatConfig` permite ajustar
`systemPrompt` y `approvalPolicy`, además de estos valores.

| Opción | Valor predeterminado |
|---|---|
| `maxSteps` | 10 pasos por turno. |
| `voiceEnabled` | `true`. Los controles requieren un reconocedor disponible. |
| `voiceLanguageTag` | `en` (etiqueta BCP 47). |
| `voiceFinalTimeout` | `null` usa el plazo según la cadencia del motor en dictado y modo voz. Son 5 segundos con parciales frecuentes (`Live`, como Web) y 60 segundos con parciales por tramos (`Chunked`, como Whisper). |

## Personalizar la interfaz

Pasa `AgentChatStyle` para configurar colores, tipografía, formas y espaciados, y
`AgentChatStrings` para los textos visibles y de accesibilidad. Para sustituir piezas, pide
`AgentChatViewModel` con `agentChatViewModel(owner = rememberAgentChatOwner())`, recoge `uiStateFlow` y conecta
`AgentChatScaffold` con `state = state` y `onIntent = model::execUiIntent`. El scaffold ofrece los slots `header`,
`messages`, `userMessage`, `assistantMessage`, `toolCall`, `approval`, `input` y `empty`.
Puedes reutilizar piezas públicas de `AgentChatDefaults` en tus slots.

Si dibujas toda la interfaz, usa `items` para los mensajes y pasos, `input` para el borrador,
`running` y `thinking` para el progreso, y `error` para fallos. Envía `UpdateInput`, `Send`,
`Cancel` o `Clear` al ViewModel mediante `execUiIntent`. `Clear` inicia una sesión nueva.
## Confirmar herramientas

La política predeterminada permite `kore_screen`, `kore_route`, `kore_history` y `kore_spec`.
El despacho, la navegación y las demás herramientas esperan confirmación. La tarjeta muestra
la descripción del intent y sus argumentos, o la ruta de destino y sus argumentos.
La UI propia puede mostrar el mismo texto con `AgentChatApproval.description`. Puedes ajustar
`AgentChatApprovalPolicy` desde la app. El driver sigue aplicando sus exclusiones, filtros
y validación de la pantalla activa.

Si cambia la instancia de pantalla mientras esperas la aprobación, `kore_dispatch` puede devolver
`stale`. El ID `screen` de la herramienta identifica la instancia que devuelve `KoreDriver.screens()`
en `KoreDriverScreen.Visible.screen`. También puede aparecer `stale` o `unavailable` si se cancela
el ViewModel después de iniciar el turno. Comprueba el resultado antes de reintentar.

En una UI propia, muestra `pendingApproval.description` y envía
`AgentChatUiIntent.Approve(id = request.id)` o `AgentChatUiIntent.Reject(id = request.id)` con el ID
de esa solicitud. El rechazo se comunica al agente. Para que `kore_screen` publique el estado
de una pantalla operable, marca su `UiState` como `@Serializable` y controla qué campos
expones al cliente del modelo.

## Habilitar voz

En Web, el chat usa el reconocedor del navegador por defecto. En Android, iOS o Desktop,
registra un `SpeechRecognizer` en Koin con el backend de tu plataforma. La voz viene
habilitada y puedes cambiar su idioma con `voiceLanguageTag`.

Con Whisper, pide el permiso antes de iniciar la escucha desde el chat. Puedes pedirlo desde
un control de la app o sustituir el slot `input` del scaffold e interceptar
`StartDictation` y `EnableVoiceMode`. Envía el intent de inicio solo si `request()` devuelve `true`.

- **Android.** Comprueba que el manifest combinado incluya `android.permission.RECORD_AUDIO`.
  Crea `AndroidMicrophonePermission(activity = activity)` en `onCreate` y llama a `request()` desde un gesto del usuario.
- **iOS.** Incluye `NSMicrophoneUsageDescription` en `Info.plist` y llama a `IosMicrophonePermission.request()`.

Con Whisper, si se intenta escuchar sin permiso, el motor devuelve `SpeechError.PermissionDenied`.
Los controles integrados muestran el aviso y permiten seguir escribiendo. Consulta la
[guía de instalación y permisos de voz](/kore/es/guides/kore-speech/).

El dictado añade texto editable al borrador. El modo voz envía la frase al detectar silencio,
pausa la escucha durante el turno o la aprobación y reanuda si el modo sigue activo.
Las aprobaciones se responden con los controles del chat. Conserva la entrada de texto como
alternativa cuando el micrófono no esté disponible.

Si dibujas tus controles, observa `state.voice` y envía estos `AgentChatUiIntent` con
`execUiIntent`.

- **Dictado.** `StartDictation` empieza, `StopDictation` pide el resultado final y
  `CancelDictation` cancela el dictado activo. Si solo escucha el modo voz, conserva la escucha y el texto parcial.
- **Modo voz.** `EnableVoiceMode` activa la escucha por turnos y `DisableVoiceMode` la desactiva.
- **Al ocultar la UI.** `StopListening` cierra la captura y conserva la conversación si el ViewModel sigue vivo.
