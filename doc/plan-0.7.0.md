# Plan de la 0.7.0. Driver, agente, documentación y deep links

La 0.7.0 permite operar la app desde código, integrar un agente en la app y consultar el proyecto desde la CLI.
También genera documentación a partir del spec y abre pantallas mediante enlaces. El plan parte del
[plan de la 0.6.0](plan-0.6.0.md) y del [esquema del Kore spec](kore-spec.schema.json).

## Estado

| Fase | Estado |
|---|---|
| 1. Runtime | Hecha |
| 2. Deep links | Hecha |
| 3. Driver | Hecha |
| 4. Agente embebido | Hecha (probada con la API real el 2026-12-08) |
| 5. MCP de desarrollo, spec y docs | Hecho |
| 6. CLI, documentación y release | Hecha (#68, tag v0.7.0) |

## Decisiones tomadas

### Módulos opcionales y herramientas (A1, A2)

- `kore-driver` ofrece `KoreDriver` en `commonMain`. Opera en el proceso de la app, sin red ni LLM. Se obtiene
  por Koin y usa la misma instancia de `KoreNavigation` que la app. KSP genera los adaptadores del driver cuando
  encuentra el módulo en el classpath.
- `kore-agent` ejecuta un agente embebido sobre el driver.
- `kore-mcp` conecta la app de debug a la CLI. La app inicia el WebSocket hacia la CLI, también desde el navegador
  y el emulador. El cliente MCP habla por stdio con `kore mcp`.

El driver y el MCP comparten herramientas fijas. El tipo de intent se pasa como argumento.
`screens()` devuelve por host la ruta, los argumentos, el estado y los intents despachables con su
`inputSchema` y `navigatesTo`. `kore_screen` incluye `description` en cada pantalla visible y en
cada destino de `navigatesTo` cuando la ruta tiene descripción. En `kore_navigate`, el esquema
de `type` enumera solo los destinos navegables y los describe en líneas con el formato
`nombre serial: descripción` o solo el nombre si falta el texto.
`navigate(type, json)` y `back(host)` pasan por los guards.
`tools()` devuelve nombre, descripción e `inputSchema` por herramienta. `call(name, argumentsJson)`
ejecuta la herramienta y devuelve JSON. El MCP consulta el proyecto aunque la app esté apagada.

```sh
claude mcp add kore -- kore mcp
```

### Despacho y estado (A3)

KSP genera un encoder por `UiState` con `@Serializable` cuando está presente `kore-driver`. Si el estado
carece de serializer, `screens()` lo indica y entrega su forma según el spec. KSP avisa por pantalla.

`KoreDriver.dispatch(type, json, host)` espera el fin de la acción o el vencimiento del plazo. Devuelve
el estado posterior, los `UiEffect` emitidos, las órdenes de navegación con su resultado y el error
de decodificación, validación o ejecución cuando corresponde. `KoreViewModel` incorpora
`dispatchAwaiting` con `@KoreInternalApi` sobre la misma cola que usa el despacho público.
En la fase 1, `dispatchAwaiting` devuelve las órdenes emitidas. En la fase 3, `KoreDriver` correlaciona
cada orden con su desenlace en el router dentro del plazo (aplicada, redirigida, cancelada o rechazada).
`dispatch(type, json)` conserva su firma y su comportamiento.

### Límites del driver y del puente (A4)

`@Action(driver = false)`, `@KoreScreen(driver = false)` y `KoreDriverPolicy.allow` limitan lo que
el driver ve y pide. Una pantalla excluida oculta su ruta, argumentos, estado e intents y rechaza la
navegación directa y el despacho. Una acción permitida, un redirect de guard o Atrás pueden llevar
a esa pantalla. La app conserva la decisión y `screens()` muestra el host como
`{"host": …, "excluded": true}`. Los resultados del driver conservan el desenlace y omiten la ruta
y el estado excluidos.

`KorePlugin.kt` incorpora `kore-driver` y `kore-mcp` para debug cuando se activa `kore.mcp=true`
en `local.properties` o con `-Pkore.mcp=true`. El puente queda fuera del build con la propiedad
desactivada. En Android se limita a variantes depurables. Con `kore.mcp` activo Gradle rechaza
las tareas de distribución pedidas directamente y omite con un aviso las que llegan por dependencia,
incluidas las que arrastran `build`, `assemble` o una tarea envoltorio como `releaseAll`.
`startKore()` abre la conexión a `127.0.0.1` o a `10.0.2.2` en el emulador Android, en el puerto de
`kore.json`. `kore mcp` crea `~/.kore/mcp/token`. El plugin incrusta en el build de debug la identidad
y la clave derivada del proyecto para autenticar ambos extremos.

### Navegaciones observadas (A5)

`KoreHostRouter` usa `ObservedController` para seguir la entrada activa por host. El router conserva
las últimas 50 navegaciones efectivas en memoria. `KoreNavigation.history` las expone como
`StateFlow<List<KoreNavigationEvent>>`. Cada evento registra host, ruta de origen, ruta final,
momento y causa. Las causas cubren acción de ViewModel, redirect de guard, back, Atrás del sistema o
del navegador, navegación externa (como Adelante o una llamada directa al controlador), navegación por texto y deep link.

`kore mcp` puede guardar eventos en `build/kore/observed.jsonl`. `kore docs --observed` incorpora
esas aristas con una marca que las distingue de las declaradas.

### Spec en disco, documentación e índice (A6, A7, A8)

La tarea `koreSpec` genera un main mínimo que imprime `koreSpecToJson()`. El plugin lo ejecuta con
el classpath JVM de la app y escribe `kore/kore-spec.json` bajo `layout.buildDirectory`. Así obtiene los guards, la Shell,
la transición y los hosts de los grafos a partir del constructor de `KoreGraph`. En una app sin
target JVM, `kore mcp` guarda el spec al conectarse la app en `build/kore/kore-spec-captured.json`.
Para leer el spec del proyecto, la CLI ejecuta `koreSpec` en el módulo y lee la ruta que anuncia
con el prefijo `kore-spec: `. Si Gradle emite `kore-spec: sin-jvm`, la CLI lee el spec capturado.
`--spec` indica un archivo explícito y evita invocar Gradle.

```sh
kore docs [--spec <archivo>] [--out docs/kore] [--observed[=<archivo>]] [--check] [--force]
```

`docs/kore/` se versiona. `index.md` lista features y grafos con su Shell y guards, y presenta un
diagrama de flujo. Cada feature tiene una página con la descripción de sus pantallas, ruta y
argumentos, grafo, Shell y guards efectivos, `deepLink` y campos de estado. Cada intent incluye su
acción, descripción, tabla de entrada derivada de `inputSchema`, `navigatesTo` y `returnsResult`.
Los flujos declarados por un ViewModel sin pantalla, como el de una Shell, parten de un nodo
con su nombre calificado en el diagrama general y en los grafos de destino.
Los diagramas Mermaid por grafo muestran los flujos declarados con aristas continuas y, con
`--observed`, los observados con aristas punteadas que indican la causa y el host. Indica la ruta con
`--observed=<archivo>`. Con `--observed` sin valor, se lee `build/kore/observed.jsonl` del módulo de la app si existe.
`llms.txt` indexa las páginas. `.kore-docs.json` registra los archivos generados y sus hashes SHA-256. La CLI lista las páginas retiradas
que elimina. `--force` permite eliminar una página retirada que cambió o cuyo hash falta,
reemplazar un archivo ajeno o reconstruir un manifiesto inválido. En CI, `kore docs --check`
compara la salida registrada con el spec actualizado e ignora los archivos ajenos. `kore init` documenta este check en `AGENTS.md`.

`index.jsonl` se genera con la documentación. Sus IDs usan los nombres calificados del grafo, la
ruta o el caso de uso, con los prefijos `graph:`, `screen:` y `usecase:`. Las acciones usan
`action:<ViewModel calificado>.<acción>:<intent calificado>` para que cada intent conserve su
identidad y su esquema de entrada. La CLI consulta el índice por texto con `kore_find(query)`
y recupera una entrada por ID con `kore_explain(id)`.

### Declaración y resolución de deep links (A9)

```kotlin
@KoreScreen(route = NoteRoute::class, graph = Session::class, deepLink = "notes/{id}")
@KoreScreen(route = OnboardingStepRoute::class, graph = Public::class, deepLink = KoreScreen.NO_LINK)
```

KSP exige `deepLink` para destinos `Screen` y sugiere un patrón si falta. `KoreScreen.NO_LINK`
excluye la pantalla de la resolución. Los diálogos y las hojas están exentos. Las pantallas de la
0.6.0 de tipo `Screen` requieren migración para compilar. `kore new screen` genera un patrón con
feature, nombre y argumentos obligatorios, como `notes/detalle/{id}`. `--deep-link` lo cambia.

Los marcadores del camino usan los nombres seriales de las propiedades de la ruta. Cada campo
sin valor por defecto debe aparecer en el camino como `{campo}`. La query admite los campos con
valor por defecto que no estén en el camino. KSP valida los campos y sugiere un patrón si faltan
marcadores obligatorios. El registro rechaza patrones duplicados y prioriza el literal en el
primer segmento donde un patrón tiene un literal y el otro un marcador. `urlFor` publica una URL
solo si al resolverla se recuperan el destino y los argumentos originales.

`KoreNavigation.open(url)` resuelve el enlace a nombre serial y JSON. Reutiliza
`KoreDestinationRegistry.resolveRoute(type, json)` y el camino de `navigate(type, json)` para
validar argumentos y ejecutar guards y redirects. Abre sobre el destino inicial del host de la
pantalla. Si el inicio salió de la pila, vuelve a colocarlo debajo del destino. Un enlace sin coincidencia devuelve `UnknownLink`.

### Recepción y URL de Web (A10)

`KoreDeepLinks.open(url)` guarda el enlace hasta que se monta `MainHost`. El esquema y los dominios
se configuran en `kore.json`. `kore init` genera los puntos de entrada de cada plataforma.

| Plataforma | Entrada |
|---|---|
| Android | Intent filter `VIEW`/`BROWSABLE` con el esquema y App Links con `autoVerify` si hay dominio. Entrega en `onCreate` y `onNewIntent`. |
| iOS | `CFBundleURLTypes` y `onOpenURL` de SwiftUI que llama a Kotlin. La guía explica el archivo del dominio para Universal Links. |
| Desktop | `main(args)` toma la URL del primer argumento. |
| Web | Lee `window.location` al arrancar. |

La guía incluye los cuatro fragmentos para apps existentes. En Web, las implementaciones JS y Wasm
de `BrowserHistory.kt` escriben el patrón de la pantalla activa, por ejemplo `/notes/42`, desde el
`MainHost` más externo. Recargar o compartir abre esa pantalla a través de los guards.
`NO_LINK`, los diálogos y las hojas conservan la URL de la pantalla enlazable que siga debajo.
Si la pila pierde su última pantalla enlazable, la barra vuelve a la raíz `/`.

### Descripción de ViewModel (A11)

`viewModels[].description` toma el texto de `@Description` de la primera ruta descrita
en orden por nombre calificado. Si ninguna ruta tiene descripción, vale `""`.

### Agente embebido (A12)

```kotlin
val agent = KoreAgent(
    driver = koinInject<KoreDriver>(),
    llm = ClaudeClient(
        baseUrl = "https://api.miapp.com/llm",
        headers = { mapOf("Authorization" to "Bearer ${session.token}") },
        model = "<modelo de Claude>",
    ),
    system = "Eres el asistente de Notas.",
    maxSteps = 10,
)
agent.messages
agent.send("Crea una nota llamada Compras")
agent.cancel()
```

El agente envía la conversación y `driver.tools()` al `LlmClient`. Ejecuta cada `tool_use` con
`driver.call` y devuelve su resultado al modelo. `beforeCall` permite pedir permiso antes de
ejecutar la herramienta. El ciclo termina con una respuesta final o al alcanzar `maxSteps`.
`messages` es el `StateFlow` de la conversación, los pasos y los resultados.

La app aporta el modelo, el prompt de sistema y la interfaz. `ClaudeClient` implementa
`LlmClient` sobre la API de mensajes de Claude con Ktor. En producción usa la URL y las cabeceras
del backend, que conserva la clave. La clave directa se reserva para desarrollo. El módulo depende
de `kore-driver`, Ktor Client con motor por plataforma y `kotlinx.serialization`.

## Diseño del spec y de las herramientas

El Kore spec añade `deepLink` como propiedad opcional de cada entrada en `screens`. Publica el
patrón declarado y conserva `schemaVersion: 2`. El esquema y el generador de pantallas se
actualizan juntos.

El WebSocket app↔CLI usa el protocolo 3. El puente usa el motor CIO de Ktor en Android y Desktop.
Gradle y la CLI calculan `projectId` con los primeros 16 bytes de SHA-256, en hexadecimal minúsculo.
La entrada es el `basePackage` de `kore.json`, un byte NUL y el campo opcional `name` del mismo
archivo, codificados en UTF-8. Si falta `name`, se usa una cadena vacía. Dos clones del mismo
proyecto comparten identidad aunque estén en directorios distintos.
Gradle y la CLI derivan la clave de 32 bytes con `HMAC-SHA256(token, "kore-mcp|" + projectId)`,
usando el texto UTF-8 del token local. El plugin incrusta el ID y la clave derivada en el código
de desarrollo. Para las pruebas del saludo se usan los bytes de la clave derivada.

Cada extremo genera un nonce aleatorio de 32 bytes.
La CLI envía el suyo como `challenge`. La app responde con `project`, su nonce y la prueba
`HMAC-SHA256(clave, "app|" + nonceCli + "|" + nonceApp)`. La CLI valida la prueba en tiempo
constante, asigna un ID de sesión y devuelve su prueba
`HMAC-SHA256(clave, "cli|" + nonceApp + "|" + nonceCli)`. La app compara esa prueba en
tiempo constante antes de publicar el catálogo, el spec, las navegaciones o atender llamadas.

```json
{"type":"challenge","protocol":3,"nonce":"<nonceCli en hex>"}
{"type":"hello","protocol":3,"project":"<projectId>","nonce":"<nonceApp en hex>","proof":"<prueba app en hex>","name":"Notas","platform":"desktop","version":"1.0","hasJvm":true}
{"type":"hello_ok","protocol":3,"id":"app-1","proof":"<prueba CLI en hex>"}
```

Si la CLI recibe un `project` distinto, envía `hello_error` con código `wrong_project`, registra
el rechazo por stderr y cierra la conexión antes de asignar una sesión o persistir datos. Esto
también ocurre si ambos proyectos usan el puerto por defecto `37941`. Tras un fallo de
autenticación, el puente se desconecta y reintenta con espera. Las mutaciones reciben el ID de sesión devuelto por
`kore_screen`. Cada llamada reenviada lleva su propio ID, nombre y argumentos. La respuesta
repite ese ID y contiene un resultado JSON o un error.

En f5b, `kore mcp` escribirá las navegaciones observadas en `build/kore/observed.jsonl` del
módulo de la app. Cada línea es un objeto JSON con la forma de `KoreNavigationEvent` que devuelve
`kore_history`. `host` es la clave del host como cadena. `from` es una ruta o `null` para una
entrada inicial y `to` es siempre una ruta. Cada ruta lleva su nombre serial en `type` y un
objeto `arguments`, vacío cuando no hay argumentos. `cause` es el nombre de
`KoreNavigationCause` y `moment` es un instante RFC 3339. `viewModel` y `action` son cadenas
opcionales cuando la navegación se atribuye a una acción.

```jsonl
{"host":"com.keltam.kore.navigation.MainHost","from":{"type":"notes","arguments":{}},"to":{"type":"detail","arguments":{"id":7}},"cause":"Action","moment":"2026-01-01T12:00:00Z","viewModel":"com.ejemplo.notes.NotesViewModel","action":"open"}
```

`docs/kore/index.jsonl` contiene un objeto por línea y una entrada por grafo, pantalla, intent con
su acción y caso de uso. Cada objeto tiene `id` estable, `kind`, `module`, `title`, `text` con un
párrafo en lenguaje natural y `links` con los IDs relacionados. Añade `schema` cuando aplica y
`source` con el archivo si KSP lo conoce. Cada ID deriva de la declaración calificada. El ID de
una acción siempre incluye el nombre calificado de su intent. Los siguientes objetos muestran los IDs de una
pantalla y su acción.

```jsonl
{"id":"screen:com.ejemplo.notes.NoteRoute","kind":"screen","module":"notes","title":"Detalle de nota","text":"Muestra la nota seleccionada.","links":["action:com.ejemplo.notes.NotesViewModel.open:com.ejemplo.notes.NotesIntent.Open"]}
{"id":"action:com.ejemplo.notes.NotesViewModel.open:com.ejemplo.notes.NotesIntent.Open","kind":"action","module":"notes","title":"Abrir nota","text":"Abre el detalle de la nota indicada.","links":["screen:com.ejemplo.notes.NoteRoute"]}
```

| Herramienta MCP | Operación |
|---|---|
| `kore_screen` | Consulta las pantallas activas con `screens()`. |
| `kore_dispatch` | Despacha un intent con `dispatch(type, json, host, screen)`. `screen` es obligatorio en la herramienta y sale de `kore_screen`. |
| `kore_navigate`, `kore_back` | Navegan por tipo y argumentos o retroceden en el host. |
| `kore_history` | Consulta `history`. |
| `kore_spec` | Lee el spec, también disponible como recurso `kore://spec`. |
| `kore_apps` | Lista las apps conectadas. |
| `kore_find`, `kore_explain` | Buscan en el índice y consultan una entrada por ID. |

Con una sola app conectada se puede omitir `app`. Cuando hay varias, `app` identifica la sesión.
Sin conexión, las herramientas de app informan que no hay una app conectada. Las herramientas
de proyecto usan el spec y el índice en disco.

## Fases

### 1. Runtime

- **Entregable.** Historial y pantalla activa por host en `KoreHostRouter`. `dispatchAwaiting`
  en `KoreViewModel`, con las órdenes emitidas.
- **Tests.** En `kore/commonTest`, verificar la cola, el estado posterior, el alcance de los efectos
  por despacho, los errores de decodificación, validación y acción, y el vencimiento del plazo.
  En `kore-navigation/desktopTest`, montar dos hosts y comprobar la entrada activa, los redirects,
  el back y el límite y orden de los 50 eventos. Compilar con KSP fixtures con `@KoreScreen` y comprobar
  que `viewModels[].description` refleja la descripción de la ruta.
- **Hecho cuando.** El runtime puede identificar la pantalla activa, atribuir la navegación a su causa
  y esperar una acción por la cola existente.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real)`.

### 2. Deep links

- **Entregable.** Declaración y validación KSP, resolución en el registro, `KoreNavigation.open(url)`,
  entrada diferida en `KoreDeepLinks`, campo del spec y URL de Web.
- **Tests.** Compilar con KSP pantallas con patrón y `NO_LINK`, diálogos y hojas sin patrón, y fixtures
  que fallen por patrón ausente, campo desconocido o argumento requerido sin cubrir. En `commonTest`
  de navegación, verificar parámetros de camino y query, defaults, duplicados al construir el registro,
  argumentos inválidos y `UnknownLink`. En `desktopTest`, abrir un enlace antes del montaje y verificar
  el inicio del host, la ruta final y un redirect de guard. En `jsTest`, ampliar `BrowserHistoryTest`
  con URL inicial, cambio de URL, Atrás y Adelante, overlays y host externo. Repetir la recarga y la
  navegación por historial en Chrome con JS y Wasm. Validar el spec exportado contra el esquema v2.
- **Hecho cuando.** Un enlace abre la ruta validada y la URL de Web permite volver a la pantalla
  compartida a través de los guards.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real y navegador para JS y Wasm)`.

### 3. Driver

- **Entregable.** `KoreDriver` en `commonMain`, registro de Koin, encoder generado bajo opt-in,
  herramientas fijas y filtros por anotación y `allow`. El driver correlaciona las órdenes que
  devuelve el runtime con su desenlace en el router dentro del plazo (aplicada, redirigida, cancelada o rechazada).
- **Tests.** Compilar fixtures KSP con y sin el módulo. Comparar la generación para estados serializables
  y el aviso y la forma del spec para los demás. En `commonTest`, verificar esquemas y resultados
  JSON de `tools()` y `call()`, y rechazar operaciones excluidas incluso por llamada directa.
  En `desktopTest`, comprobar despacho por host, efectos, navegación y back con guards, historial
  y spec. Ejecutar la muestra de Notas con el driver conectado a su `KoreNavigation`.
- **Hecho cuando.** El driver puede consultar y operar la pantalla activa de Notas y aplica los mismos
  límites al listar y ejecutar operaciones.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real y muestra Desktop)`.

### 4. Agente embebido

- **Entregable.** `KoreAgent`, `LlmClient`, `ClaudeClient`, `beforeCall` y flujo de mensajes.
- **Tests.** Compilar el módulo con sus motores Ktor por plataforma. En `commonTest`, usar un
  `LlmClient` falso para verificar herramientas y resultados en la conversación, permiso denegado,
  respuesta final, límite de pasos y cancelación. Verificar el payload de Claude, la URL y las
  cabeceras con un motor de prueba. En la muestra de Notas, ejecutar manualmente una petición de
  creación de nota con la API real y comprobar el resultado en la app y en `messages`.
- **Hecho cuando.** La muestra completa el ciclo con la API real y los tests reproducen el ciclo
  con un cliente falso.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real y API de Claude)`.

### 5. MCP de desarrollo, spec y docs

- **Entregable.** Tarea `koreSpec` en el plugin, generación de Markdown, Mermaid, `llms.txt` e índice JSONL,
  `kore mcp` por stdio con el SDK oficial de MCP para Go (`github.com/modelcontextprotocol/go-sdk`),
  y puente `kore-mcp` con clave por proyecto.
- **Tests.** En `cli/`, ejecutar `go test ./...`. Comparar golden de índice, página de feature,
  tabla de argumentos, Mermaid con y sin eventos observados, `llms.txt` e `index.jsonl`. Probar
  `--check` con archivos vigentes, faltantes y modificados. Probar lectura de spec, búsqueda y
  explicación sin app, selección de una o varias apps, token y versión inválidos y correlación de
  respuestas. En `commonTest` del puente, verificar mensajes versionados y errores de herramientas.
  En un proyecto de `kore init`, ejecutar `./gradlew koreSpec` y comparar sus grafos con el registro
  de la app. Compilar con y sin `kore.mcp` y comprobar los classpaths de debug y release. Conectar
  Desktop, Web y Android depurable a la CLI, exportar el spec desde una app sin JVM y regenerar
  los diagramas con los eventos recogidos.
- **Hecho cuando.** La CLI responde sobre el proyecto sin app y opera una app depurable autenticada.
  La tarea JVM y el puente permiten obtener el spec que consume `kore docs`.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real y conexión local desde navegador y emulador)`.

### 6. CLI, documentación y release

- **Entregable.** Plantillas de `kore init` con recepción de enlaces, configuración en `kore.json`
  y check en `AGENTS.md`. Patrón y flag `--deep-link` en `kore new screen`. Guías del driver, agente,
  MCP de desarrollo y deep links. Tutorial, referencia, CHANGELOG, `var version` en `cli/cli.go`
  a `0.7.0` y tag de release `v0.7.0`.
- **Tests.** En `cli/`, ejecutar `go test ./...` con los golden `init`, `init-no-shell`, `init-web`,
  `screen`, `screen-feature-graph` y `screen-shell`. Cubrir patrón por defecto con argumentos,
  `--deep-link`, esquema y dominios, y los puntos de entrada generados. Compilar proyectos de
  `kore init` con Shell, sin Shell y con Web. Probar Android en arranque y con la app abierta
  mediante `adb`, iOS en simulador, Desktop con un argumento y Web con una URL pegada. Ejecutar
  sobre el proyecto los pasos del tutorial y `kore docs --check`. Verificar artefactos con
  `publishToMavenLocal` y comprobar los binarios de la CLI y su versión.
- **Hecho cuando.** Las plantillas abren enlaces en sus plataformas, las guías se reproducen y el
  tag identifica los artefactos y binarios de la 0.7.0.
- **Ejecutor.** `codex`. Verificación con `claude (Gradle real, simuladores y artefactos de release)`.

## Después de la 0.7.0

- HTML de `kore docs`.
- App Functions (Android) y App Intents (iOS) generados desde el spec.
- Agente remoto por WebSocket con autenticación.
- Registro del esquema de URL en el SO para Desktop.
- Embeddings para el índice.
