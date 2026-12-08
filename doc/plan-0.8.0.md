# Plan de la 0.8.0. Voz y chat del agente

La 0.8.0 incorpora dictado y modo voz en `kore-speech`, y una interfaz de conversación para
`KoreAgent` en `kore-agent-ui`. Parte del [plan de la 0.7.0](plan-0.7.0.md), la
[guía del agente](../site/src/content/docs/guias/agente.md) y la
[guía del driver](../site/src/content/docs/guias/driver.md).

## Estado

| Fase | Estado |
|---|---|
| 1. Base de voz | Hecha (#71) |
| 2. Whisper por plataforma | Hecha (#72) |
| 3. Voz en Web | Hecha (#74) |
| 4. ViewModel del chat | Hecha (#75) |
| 5. Componentes y burbuja | Hecha (#76) |
| 6. Voz en el chat | Hecha (#77) |
| 7. Muestra y documentación | Hecha (#78) |

## Decisiones tomadas

### Voz independiente (A1)

`kore-speech` ofrece `SpeechRecognizer`, `SpeechEvent`, estados de disponibilidad y errores,
`DictationController` y `VoiceModeController`. El dictado incorpora texto editable y conserva
las ediciones del usuario. El modo voz emite una frase por turno al detectar silencio. La app
decide qué hacer con esa frase. Ambos se activan mediante una acción del usuario y tienen parada
y cancelación. La API común funciona sin Compose, agente ni Koin.

| Alcance | Piezas |
|---|---|
| Entra | Eventos de preparación, escucha, nivel, transcripción, parcial, final y fallo. Sesiones cancelables, detección de actividad de voz, silencio configurable, permisos de micrófono, captura por plataforma y descarga del modelo. |
| Se adapta | `VoiceActivityDetector` usa niveles donde el motor los entrega. `VoiceSilence` usa un umbral común y admite ajustes por idioma. `SpeechCorrections` ofrece correcciones opcionales de la app, con identidad por defecto. El botón de dictado se integra en el chat a partir del estado público de voz. |
| Queda fuera | Palabra de activación, escucha en segundo plano, señal sonora de activación, síntesis de voz, diccionarios de aplicación y adjuntos. |

El idioma se configura con una etiqueta BCP 47 por sesión. Web recibe la etiqueta completa.
Whisper usa el idioma base que admita el motor, con error claro para valores no soportados.
Los controladores limitan la duración de cada frase, descartan resultados tardíos y liberan el
micrófono al salir, cancelar o fallar.

### Plataformas y dependencias (A2)

| Plataforma | Motor y permiso |
|---|---|
| Android | Whisper local por Llamatik con PCM de `AudioRecord`. El consumidor de voz declara `RECORD_AUDIO` y lo solicita en ejecución desde su Activity. |
| iOS | Whisper local por Llamatik con captura de AVFoundation. La app incluye `NSMicrophoneUsageDescription` y solicita autorización de micrófono. |
| Desktop | Whisper local por Llamatik con Java Sound. Detectar dispositivo ausente, captura bloqueada y fallos del sistema. Documentar permisos del empaquetado cuando correspondan. |
| Web JS y Wasm | Web Speech API con detección de `SpeechRecognition` o `webkitSpeechRecognition`. El navegador gestiona la autorización iniciada por un gesto. Distinguir API ausente, contexto no habilitado, permiso denegado, micrófono ausente y fallo de servicio. El navegador puede usar un servicio remoto. |

En Web, compartir en un source set intermedio la máquina de sesión y el mapeo de eventos.
JS enlaza con el navegador desde su adaptador. Wasm declara un puente de interop con
`@JsFun` y callbacks con tipos compatibles con Kotlin/Wasm para inicio, parada, cancelación,
resultados y errores. Usar las señales de fin de habla y avance de transcripción como entrada
al cierre de turno cuando el navegador carezca de niveles. Una sesión finaliza una sola vez,
incluso cuando llegan eventos de resultado y de fin consecutivos. El chat deja disponible
la entrada de texto cuando la voz está deshabilitada o no disponible.

El motor Whisper se publica como backend opcional `kore-speech-whisper` para Android, iOS y
Desktop. `kore-agent-ui` depende de `kore-speech`, que incluye Web y acepta un reconocedor
inyectado. Las apps que habilitan Whisper añaden su backend, lo registran como `SpeechRecognizer` en Koin y
adoptan minSdk 26 en Android o JVM 21 en Desktop. El runtime, el chat de texto y las apps sin
ese backend conservan minSdk 24 y JVM 17. Tampoco reciben los binarios nativos ni descargan el modelo.
En Web basta habilitar el reconocedor del navegador. La fábrica de Whisper prepara el modelo
al activar voz, informa progreso, verifica versión e integridad, guarda en caché mediante
escritura temporal y reutiliza el archivo en sesiones posteriores. La descarga admite cancelación
y reintento y no requiere volver a descargar un archivo válido.

### ViewModel, herramientas y permisos (A3)

`kore-agent-ui` depende de `kore`, `kore-compose`, `kore-agent` y `kore-speech`.
`AgentChatViewModel` usa el MVI de Kore y posee una sesión de `KoreAgent`. El estado expone
`items`, `input`, `running`, `pendingApproval`, `error` y voz. Los intents son
`UpdateInput`, `Send`, `Cancel`, `Approve`, `Reject`, `Clear`, y los de inicio, parada y
cancelación de dictado y modo voz. El estado de voz admite disponibilidad, preparación,
escucha, transcripción y error. Se permite un turno activo. El envío se ejecuta en un trabajo
del ViewModel para que la cola MVI siga atendiendo cancelación y confirmaciones.

La proyección de mensajes omite `ToolResult` en `items` y conserva esos bloques en la
conversación con el modelo. Los pasos muestran su estado y usan la descripción del intent
publicada por el catálogo del driver para `kore_dispatch` (host, pantalla, tipo de intent).
Reutilizar la precedencia de `@Description` de `screens()`. Usar la descripción de la
herramienta o su nombre como respaldo si falta el dato o cambió la pantalla. La conversación
vive en memoria mientras viva el ViewModel. `Clear` cancela y espera el turno, limpia la
aprobación y reinicia la sesión, incluido el historial del modelo. Una vez iniciada una
llamada a `kore_navigate`, `kore_back` o `kore_dispatch`, Cancel y Clear esperan y publican
su resultado. El despacho conserva el plazo del driver. El chat sigue ocupado hasta
completar la espera y el turno termina sin otra consulta al modelo. Clear limpia la conversación después de publicar el resultado. Los efectos ya ejecutados
en la app se conservan. La interfaz muestra «Pensando…» hasta recibir pasos o respuesta,
sin streaming.

`beforeCall` consulta la política de la app. Por defecto, `kore_screen`, `kore_history`
y `kore_spec` se ejecutan directamente. `kore_dispatch`, `kore_navigate` y `kore_back`
requieren confirmación, igual que toda herramienta nueva sin clasificación. `kore_find`
y `kore_explain` son consultas del MCP de la CLI. El catálogo del agente embebido sigue
siendo el del driver. La política de confirmación puede personalizarse y el driver sigue
aplicando sus propios filtros.

La solicitud se publica en `pendingApproval` con un ID por llamada y turno.
`Approve` y `Reject` resuelven solo esa solicitud. Rechazar devuelve la denegación al
agente. Cancelar, limpiar o destruir el ViewModel cancela la espera. Los eventos duplicados
o de un turno anterior se descartan. Una aprobación por voz se presenta en pantalla para
que el usuario la responda con los controles del chat.

### Navegación y registro de Koin (A4)

El chat se compone en un contenedor que comparte el ámbito de la app con `KoreNavHost`.
En modo burbuja o panel se dibuja encima del host y en modo embebido ocupa el espacio
asignado por su llamador. Su ViewModel se obtiene de un propietario de ciclo de vida situado
fuera de las entradas del navegador. Expandir, minimizar, navegar y recrear la composición
conservan la sesión mientras viva el `LocalViewModelStoreOwner` que envuelve el chat. El
registro del chat se restaura con el estado guardado cuando está disponible.

`KoreDriver.screens()` recorre `navigation.activeHosts()` y `activeScreen(host)`. El
despacho valida el intent declarado para la ruta activa y usa el ViewModel ligado a esa
entrada. Los destinos del driver vienen de `modules[].screens` del spec. KSP genera esas
entradas a partir de composables `@KoreScreen`. Por ello, el chat se registra como
`@KoreModel` en Koin y se monta sin `@KoreScreen`, destino, grafo ni asociación a una entrada
del router. Puede figurar en `viewModels` del spec como modelo MVI. Las herramientas de
pantalla, navegación y despacho quedan limitadas a los destinos reales de la app.
La fase 4 verifica la exclusión del chat con llamadas directas al driver.

La app registra su `LlmClient` en Koin. El módulo compila `AgentChatViewModel` y sus
`@Action` con `kore-compiler` y publica su definición de ViewModel con
`KoreModuleHint` y un ID estable y único. En el repositorio se usa el procesador del
proyecto para generar el registro de la librería con `kore.app=false`.

- `kore-gradle-plugin` configura KSP y genera el arranque. En la ruta de descubrimiento,
  `ModuleHintResolver` lee del classpath los objetos compilados en el paquete generado
  que llevan `@KoreModuleHint`. `KoreProcessor` selecciona las pistas, atendiendo
  exclusiones, y `KoinModuleGenerator` genera `koreModules` con sus módulos.
  `GenerateKoreStart` aplica la configuración de la app y carga `koreModules` en Koin.
- Una app con descubrimiento agrega la dependencia de compilación de `kore-agent-ui`,
  registra su `LlmClient` y llama a `startKore`. Una app con arranque propio de Koin
  carga `AgentChatKore().koinModule`. Si también carga `koreModules` para conservar
  los registros de la app, excluye la pista `com.gucodero.kore.agent.ui.AgentChatKore`
  del descubrimiento.
- Probar con artefactos publicados en Maven local, además de dependencias de proyecto.
  `kore-agent` expone `kore-driver` en su API. La app debe tener el driver visible a KSP
  para generar el registro de `KoreDriver` en el módulo de la app junto con navegación.
  Verificar esa visibilidad por target y usar una dependencia directa si la variante
  consumidora oculta el driver. El módulo del chat registra el ViewModel, con
  `KoreDriver` y `LlmClient` inyectados.

### Componentes y modos de uso (A5)

- `AgentChatScaffold` usa Compose Foundation y expone los slots `header`, `messages`,
  `userMessage`, `assistantMessage`, `toolCall`, `approval`, `input` y `empty`.
  `AgentChatDefaults` ofrece las piezas públicas para sustituirlas por partes.
  `AgentChatStyle` reúne colores, tipografía, formas y espaciados.
  `AgentChatStrings` reúne los textos visibles y de accesibilidad. El código y las
  dependencias directas de `kore-agent-ui` quedan libres de Material y Material3.
  Se conserva Material3 transitivo porque `kore-compose` lo usa en `BottomSheetUiSubstate`.
- `AgentChat(config = AgentChatConfig(...))` resuelve el ViewModel desde Koin y ofrece
  burbuja, panel y embebido. Una app puede usar el composable directo, personalizar el
  scaffold y sus piezas, o consumir solo el ViewModel con su propia UI. El modo
  embebido requiere un alto acotado.
- La burbuja única se arrastra libremente por el área disponible y se ancla al borde
  lateral más cercano al soltar. Se minimiza a pestaña, se restaura y se expande a panel.
  Guarda el borde y la posición vertical relativa para recolocarse al redimensionar,
  respetar insets y mantener los controles accesibles en ventanas pequeñas y RTL.
  Alt+flechas mueve la burbuja y las flechas solas navegan el foco.
  Adaptar la geometría y los gestos a un único chat. Quedan fuera las pilas, los grupos,
  los menús de burbujas y el arrastre entre ventanas.
- Incluir indicador de espera, pasos de herramientas, confirmación, barra de entrada
  y Markdown de respuesta con bloques de texto, listas y código. Ofrecer estados de
  error y acciones accesibles por teclado. Quedan fuera las tarjetas de preguntas,
  las reacciones y el revelado progresivo de texto.

## Fases

Cada fase es un PR que compila de forma independiente y pasa `./gradlew build`.
Los adaptadores aún pendientes pueden devolver voz no disponible. La verificación de cada
fase incluye sus pruebas específicas, además del build.

### 1. Base de voz

- **Entregable.** Módulo publicable `kore-speech` con contrato común, controladores,
  idioma, disponibilidad, permisos como contrato y reconocedor falso para las pruebas.
- **Tests.** En `commonTest`, cubrir texto editado durante el dictado, parcial y final,
  silencio con y sin frase, ruido, pausa, cancelación, eventos tardíos y cambio de idioma.
- **Hecho cuando.** Una app sin agente usa dictado y recibe una frase por turno de voz.

### 2. Whisper por plataforma

- **Entregable.** Backend opcional con Llamatik, captura PCM, permisos de Android, iOS y
  Desktop, almacenamiento del modelo y requisitos de build aislados.
- **Tests.** Cubrir formato de audio, caché válida y dañada, descarga interrumpida,
  reintento, permiso denegado y liberación del dispositivo. Probar dictado y silencio en
  los tres targets. Compilar y consumir artefactos con y sin backend. Comprobar el manifest
  combinado en Android 24 y la resolución y ejecución en JVM 17 sin backend. Ejecutar
  consumidores de voz en Android 26 y JVM 21.
- **Hecho cuando.** Las tres plataformas transcriben localmente después de preparar
  el modelo y el backend no llega al classpath de los consumidores sin Whisper.

### 3. Voz en Web

- **Entregable.** Reconocedor compartido con interop JS y Wasm, permisos gestionados
  por el navegador y fallback de texto.
- **Tests.** Compilar los dos targets y probar los mismos casos de contrato con un
  puente simulado. En navegador, verificar permiso concedido y denegado, API ausente,
  cancelación, idioma, parciales, cierre por silencio y reinicio de escucha. Verificar
  que ninguna variante Web resuelve Llamatik.
- **Hecho cuando.** JS y Wasm dictan y cierran turnos en un navegador compatible y
  notifican la indisponibilidad en los demás.

### 4. ViewModel del chat

- **Entregable.** MVI, registro Koin, proyección del historial, política predeterminada
  y puente de aprobación.
- **Tests.** Con `LlmClient` falso, cubrir envío, estado de espera, nombres del
  catálogo, ocultación de resultados, confirmación configurable, rechazo, cancelación,
  limpieza y aprobación obsoleta. Probar una librería publicada vía Maven local con
  arranque automático y manual de Koin y comprobar que la app aporta el cliente. Montar
  el ViewModel junto a Notas y comprobar que `screens()` lista Notas y que el chat
  carece de ruta e intents operables mediante `kore_navigate` o `kore_dispatch`.
- **Hecho cuando.** Una app obtiene el ViewModel de Koin y completa un turno con
  confirmación sin registrar el chat en navegación.

### 5. Componentes y burbuja · Hecha (#76)

- **Entregable.** Scaffold, defaults, estilo, textos, Markdown y los tres modos de montaje.
- **Tests.** Sustituir cada slot y verificar renderizado de espera, mensajes, pasos y
  aprobación. Probar anclaje en ambos bordes, pestaña, restauración, panel, teclado,
  RTL, cambio de tamaño y navegación de la app con la sesión viva. Comprobar el
  código y las dependencias directas con `checkNoMaterial`.
- **Hecho cuando.** Los tres modos muestran el mismo estado y la burbuja sigue
  accesible al cambiar el tamaño de la ventana.

### 6. Voz en el chat · Hecha (#77)

- **Entregable.** Dictado que actualiza el borrador y modo manos libres que envía una
  frase al detectar silencio. La escucha se pausa mientras el agente procesa o espera
  aprobación y se reanuda al quedar libre si el modo sigue activo.
- **Tests.** Cubrir voz apagada, permiso denegado, conservación de texto tecleado,
  exclusión mutua entre dictado y modo voz, un solo envío por frase, cancelación y
  limpieza durante escucha o aprobación. Comprobar la liberación del micrófono al
  cerrar el chat y la reanudación con el backend real.
- **Hecho cuando.** Se puede conversar por voz sin perder el control manual ni
  ejecutar mutaciones pendientes de confirmación.

### 7. Muestra y documentación · Hecha (#78)

- **Entregable.** Muestra Desktop con burbuja sobre Notas y ejemplos de uso directo,
  estilo propio y solo ViewModel. `NotesUiState` y `Note` pasan a `@Serializable`.
  Para `ResourceState<List<Note>>`, usar un serializer local a la muestra que exponga
  variante, datos y mensaje y omita `Throwable`. Actualizar el sample de voz a JVM 21.
  Añadir guías de `kore-agent-ui` y `kore-speech` al sitio y la entrada 0.8.0 al
  [CHANGELOG](../CHANGELOG.md).
- **Tests.** Ejecutar la muestra con cliente falso y con el servicio real configurado
  por la app. Verificar en `kore_screen` el estado de Notas, incluida una lista cargada
  y un error de carga. Reproducir una consulta, una mutación aprobada y otra rechazada.
  Probar los tres ejemplos de integración, construir el sitio y seguir sus guías.
- **Hecho cuando.** La muestra permite consultar y operar Notas con el chat y las
  guías reproducen la integración en cada plataforma.

## Riesgos

| Riesgo | Cómo se verifica |
|---|---|
| Llamatik eleva los requisitos por transitividad o falla al empaquetar binarios. | Inspeccionar metadatos y variantes publicadas, manifest y classpaths de consumidores con y sin Whisper. Ejecutar voz en hardware de cada plataforma. |
| Permisos y eventos Web varían por navegador, y Wasm añade un límite de interop. | Probar JS y Wasm en la misma matriz de navegadores con contexto seguro, permisos alternos y un navegador sin API. |
| Ruido, pausas o parciales tardíos duplican o adelantan envíos. | Probar el controlador con reloj controlado, audio real y pérdida de foco o dispositivo. Correlacionar resultados con la sesión activa. |
| Las pistas de Koin se resuelven en el repositorio pero faltan en una variante publicada. | Consumir los artefactos desde fuera del build y resolver ViewModel, driver y cliente en cada arranque admitido. |
| Una confirmación sobrevive al turno o apunta a una pantalla que cambió. | Correlacionar aprobaciones por turno y llamada. Probar cancelación, IDs obsoletos y el rechazo `stale` del driver. |
| La burbuja queda inaccesible al redimensionar o interfiere con Notas. | Probar insets, foco, restauración y ventanas pequeñas con el chat abierto y minimizado. |
