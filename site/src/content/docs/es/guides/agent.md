---
title: Agente embebido
description: Integra un asistente que consulta y opera tu app mediante las herramientas de Kore.
---

Agrega el módulo opcional en `commonMain` con la misma versión de Kore que usa la app:

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-agent:0.2.0")
```

Crea un `KoreAgent` con el `KoreDriver` del ámbito de navegación de la app.
El agente ofrece al modelo las herramientas del driver y ejecuta las llamadas en orden.
La app aporta las instrucciones y los permisos. Para montar una interfaz con los componentes
de Kore, consulta la [guía del chat](/kore/es/guides/kore-agent-ui/).

El modelo recibe el JSON de las herramientas. En `kore_dispatch` ve el tipo de cada efecto y, cuando está
disponible, su contenido serializado en `effects[].content`.

Para llegar a un destino, el modelo puede consultar `kore_route` con su nombre serial en `to`.
Si `direct` es `true`, `inputSchema` describe los argumentos de `kore_navigate`. Para seguir `path`,
consulta `kore_screen` antes de cada paso y usa el ID de instancia al despachar.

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

En producción, el backend recibe `POST /llm/v1/messages`, autentica a la app y llama a Claude con
la clave que guarda en el servidor. `headers` puede suspender y se evalúa una vez por llamada a
`complete`. Los reintentos reutilizan esas cabeceras.
Usa `ClaudeClient(apiKey = claveDelEntorno)` con la API directa solo en desarrollo. En el navegador,
la clave queda expuesta en las peticiones.
Cierra el cliente con `client.close()` al terminar la sesión.

- `agent.send(text = texto)` suspende hasta terminar el turno. Un segundo envío simultáneo falla con
  `IllegalStateException`.
- `agent.messages` es un `StateFlow` con el texto, los estados de las llamadas, sus resultados y
  los errores. La app puede recogerlo para mostrar el progreso.
- `beforeCall` puede suspender para pedir confirmación. Si devuelve `false`, el modelo recibe un
  resultado de error para esa llamada. Las restricciones del driver siguen aplicándose.
- `maxSteps` limita las respuestas del modelo por turno, incluidas las pausas.
- El historial conserva el mensaje del usuario y cada tanda de herramientas con sus resultados.
  Si el último mensaje del historial es del usuario, el siguiente `send` añade su texto a ese
  mensaje, después de los resultados que contenga.
- `agent.cancel()` cancela el turno activo. Si interrumpe una tanda, el historial conserva los
  resultados disponibles y registra un error por cada llamada que quedó sin resultado. Las
  acciones ya realizadas conservan su efecto y el progreso del turno queda en `messages`.

Para conectar otro proveedor, implementa `LlmClient.complete(request: LlmRequest): LlmResponse`.
Traduce los roles, el contenido y las herramientas del request y devuelve los bloques del asistente
con su `LlmStopReason`. Usa `LlmBlock.Opaque` para conservar bloques específicos del proveedor y
devuélvelos íntegros cuando aparezcan en el historial.
