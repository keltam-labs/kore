---
title: Agente embebido
description: Integra un asistente que consulta y controla tu app con las herramientas de Kore.
---

Agrega el módulo opcional `kore-agent` a `commonMain`. Usa la misma versión de Kore que en el resto de la app.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent:0.3.0")
```

Al crear `KoreAgent`, pásale el `KoreDriver` del ámbito de navegación de tu app. El agente envía al
modelo el catálogo de herramientas del driver y ejecuta las llamadas en orden. Tú defines las instrucciones
y decides qué llamadas permitir. Para crear la interfaz con los componentes de Kore, consulta la
[guía del chat](/kore/es/guides/kore-agent-ui/).

El modelo recibe el JSON de las herramientas. En `kore_dispatch` ve el tipo de cada efecto y, cuando está
disponible, su contenido serializado en `effects[].content`.

Para llegar a un destino, el modelo puede consultar `kore_route` con su nombre serial en `to`.
Si `direct` vale `true`, `inputSchema` describe los argumentos de `kore_navigate`. Para seguir `path`,
busca el `host` de cada paso en `kore_screen` y pasa el ID de la instancia activa a `kore_dispatch`.
El campo `screen` del paso contiene el nombre serial de la ruta.

Si tu app consulta el [driver](/kore/es/guides/driver/)
directamente, usa `KoreDriverScreen.Visible.host` para despachar en Kotlin y la cadena `host` de
`kore_screen` para llamar a las herramientas.

```kotlin
import com.keltam.kore.agent.ClaudeClient
import com.keltam.kore.agent.KoreAgent
import com.keltam.kore.driver.KoreDriver

val client = ClaudeClient(
    baseUrl = "https://api.miapp.com/llm",
    headers = { mapOf(pair = "Authorization" to "Bearer ${session.token}") },
)
val agent = KoreAgent(
    driver = koin.get<KoreDriver>(),
    llm = client,
    system = "Eres el asistente de Notas.",
    maxSteps = 10,
    beforeCall = { call -> confirmarEnLaApp(call = call) },
)
```

En producción, guarda la clave de la API en el servidor. Con la `baseUrl` del ejemplo, tu backend
recibe `POST /llm/v1/messages`, autentica la app y llama a Claude. Por cada llamada a `complete`,
`ClaudeClient` ejecuta una sola vez la función de suspensión `headers` y reutiliza esas cabeceras en
los reintentos.

Reserva el acceso directo con `ClaudeClient(apiKey = claveDelEntorno)` para desarrollo. En el navegador,
las solicitudes exponen la clave. Cierra el cliente con `client.close()` al terminar la sesión.

- `agent.send(text = texto)` suspende la corrutina hasta que termina el turno. Si envías otro mensaje
  durante ese turno, la segunda llamada lanza `IllegalStateException`.
- Observa `agent.messages` para mostrar el progreso. Este `StateFlow` contiene el texto, el estado de
  cada llamada, los resultados y los errores.
- Usa `beforeCall` para esperar la confirmación del usuario. Si devuelve `false`, el modelo recibe un
  error para esa llamada. El driver sigue aplicando sus restricciones.
- `maxSteps` debe ser positivo y limita la cantidad de respuestas del modelo por turno, incluidas las
  pausas. Si el agente alcanza el límite sin terminar el turno, informa del error en `messages`.
- El historial conserva el mensaje del usuario y cada grupo de llamadas con sus resultados. Si el último
  mensaje es del usuario, el siguiente `send` agrega el texto a ese mensaje después de los resultados.
- `agent.cancel()` pide cancelar el turno. El agente omite las llamadas que aún no han empezado. Si
  `kore_dispatch`, `kore_navigate` o `kore_back` está en curso, espera el resultado y lo publica en
  `messages` sin volver a consultar al modelo. El plazo de `dispatch` sigue vigente. Las acciones
  completadas conservan sus efectos y `messages` mantiene el progreso del turno. Si se interrumpe un
  grupo de llamadas, el historial conserva los resultados disponibles y registra un error por cada
  llamada sin resultado.

Para conectar otro proveedor, implementa la función de suspensión
`LlmClient.complete(request: LlmRequest): LlmResponse`. Adapta los roles, el contenido y las herramientas
al formato del proveedor. Devuelve los bloques del asistente y su `LlmStopReason`. Conserva los bloques
específicos del proveedor en `LlmBlock.Opaque` y devuélvelos sin cambios cuando aparezcan en el historial.
