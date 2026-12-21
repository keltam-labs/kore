---
title: MCP de desarrollo
description: Consulta el proyecto y opera una app depurable desde un cliente MCP.
---

`kore mcp` expone el spec y el índice del proyecto. Al arrancar una app con el puente habilitado,
el cliente MCP también puede consultar la pantalla activa, despachar intents y navegar mediante el driver.

## Conectar el proyecto y la app

1. Instala la CLI de la misma versión que la app y, desde la raíz donde está `kore.json`, registra el servidor.

   ```sh
   claude mcp add kore -- kore mcp
   ```

   Si el cliente se ejecuta desde otra carpeta, usa una ruta absoluta.

   ```sh
   claude mcp add kore -- kore mcp --dir /ruta/al/proyecto
   ```

2. Agrega `kore.mcp=true` al `local.properties` de la raíz, o pasa `-Pkore.mcp=true` al arrancar.
   La opción de Gradle tiene precedencia. En un proyecto de `kore init`, puedes probar Desktop así.

   ```sh
   ./gradlew :apps:main:run -Pkore.mcp=true -Pkore.ios=false
   ```

3. Abre una sesión del cliente MCP y llama a `kore_apps`. Cuando aparezca tu app, llama a
   `kore_screen`. Si abres la CLI después de la app, el puente vuelve a intentar conectarse automáticamente.

`startKore()` arranca el puente en los targets habilitados: Android, Desktop (JVM) y Web (JS y Wasm).
En iOS no hay puente: las herramientas de proyecto funcionan igual y la app se prueba desde otra
plataforma. En Android el plugin lo incorpora a las
variantes depurables y les añade un manifiesto de desarrollo con permiso de Internet y tráfico
WebSocket local sin TLS. En una app Kotlin Multiplatform con launcher Android separado, aplica el
plugin de Kore al launcher y declara `kore { androidHost(sharedPackage = "com.ejemplo.app") }` con el paquete de
la app compartida. Llama al `startKore` generado en el `namespace` del launcher. Los proyectos
nuevos generados por `kore init` ya traen ese enlace.

Con `kore.mcp` activo no se empaqueta release en ninguna plataforma. Gradle rechaza las tareas
de distribución pedidas directamente y omite con un aviso las que entran al grafo como
dependencias. Así puedes ejecutar `build` o `assemble` para desarrollo. Una tarea envoltorio
como `releaseAll` tampoco ejecuta las acciones de distribución. El driver puede quedar en las
compilaciones comunes mientras la propiedad esté activa.
Usa `-Pkore.mcp=false` para empaquetar. En Web, abre el servidor de desarrollo desde `localhost`
o `127.0.0.1` para que el navegador habilite Web Crypto. Si configuraste una política CSP, permite
`ws://127.0.0.1:<puerto>` en `connect-src`.

En Android el puente intenta conectarse primero a `127.0.0.1:<puerto>`.
`kore mcp` configura `adb reverse tcp:<puerto> tcp:<puerto>` para cada dispositivo nuevo o reconectado
que esté listo. Busca `adb` en `PATH`, luego en `ANDROID_HOME`,
`ANDROID_SDK_ROOT` y el `sdk.dir` de `local.properties` si contiene una ruta absoluta.
La CLI ignora las rutas relativas de `sdk.dir` con un aviso por stderr. El servidor MCP sigue
disponible si falta `adb`. Para conectar un dispositivo físico, activa la depuración
USB, conéctalo a la computadora y autoriza la conexión de depuración en el dispositivo.

Solo en el emulador, si falla la apertura del WebSocket por loopback, el puente prueba
`10.0.2.2`. Android 17 o posterior requiere el permiso de red local en tiempo de ejecución,
`ACCESS_LOCAL_NETWORK`, para acceder a esa dirección. Por eso se prefiere loopback con
`adb reverse`, que funciona sin ese permiso.

## Herramientas

Los argumentos se pasan como un objeto JSON. Los campos entre paréntesis son opcionales.
`app`, `host`, `screen`, `type`, `query` e `id` son cadenas, `json` es un objeto y `refresh` es booleano.

| Herramienta | Entrada | Salida JSON |
|---|---|---|
| `kore_apps` | `{}` | Lista de sesiones. `id`, `name`, `platform` y `version` son cadenas. |
| `kore_screen` | (`app`) | Objeto con `app` (cadena) y `screens` (lista de pantallas). |
| `kore_dispatch` | `app`, `type`, `json`, `screen`, (`host`) | Objeto con el estado, los efectos y la navegación. |
| `kore_route` | `to`, (`app`, `host`) | Acceso directo, esquema de argumentos si es directo y camino por intents. |
| `kore_navigate` | `app`, `type`, `json` | Objeto de navegación al destino con nombre serial `type`. |
| `kore_back` | `app`, (`host`) | Objeto de navegación. Sin `host`, retrocede en el host principal. |
| `kore_history` | (`app`) | Lista de eventos de navegación. |
| `kore_spec` | (`app`, `refresh`) | Objeto del spec con `schemaVersion` (entero) y `modules` (lista de objetos). |
| `kore_find` | `query`, (`refresh`) | Lista de entradas del índice que coinciden en ID, título o texto. |
| `kore_explain` | `id` | Objeto con la entrada del índice. Devuelve un error MCP si el ID es desconocido. |

### Elegir la sesión

- **Sin apps.** Omite `app` en `kore_spec` para consultar el spec del proyecto. `kore_screen`, `kore_route` y
  `kore_history` devuelven `no app connected` si el puente está disponible.
- **Una app.** Puedes omitir `app` en `kore_screen`, `kore_route`, `kore_history` y `kore_spec`. Usan la sesión conectada.
- **Varias apps.** Pasa el ID de sesión en `app` para esas cuatro herramientas. Obtén el ID con `kore_apps`.

`kore_dispatch`, `kore_navigate` y `kore_back` siempre requieren `app`. Si la app se reconecta, vuelve a llamar a
`kore_apps`. El recurso `kore://spec` devuelve el spec del proyecto en JSON, igual que el que lee `kore docs`.

`kore_find` y `kore_explain` consultan el proyecto aunque haya una app conectada. Usan `docs/kore/index.jsonl`
si existe y el spec del proyecto si falta. La CLI puede reutilizar el spec y el índice entre consultas.
Usa `"refresh": true` en `kore_find` para recargar el índice, o en `kore_spec` sin apps para recargar
el spec del proyecto desde disco. El driver conectado filtra `kore_spec` en cada consulta, con o sin `refresh`.

En el esquema de `kore_navigate` que publica la app, `type.enum` contiene los destinos navegables.
`type.description` lista cada destino en una línea como `nombre serial: descripción` o solo con su nombre serial.

### Campos de las respuestas

La CLI devuelve el JSON serializado en `content[0].text`, con `content[0].type` igual a `text`.
Comprueba primero `isError`. Si vale `true`, el texto contiene un objeto con `code` y `message` para los
errores del puente. Otros fallos, como el rechazo de argumentos por la CLI, pueden llegar como texto simple.

- Una **ruta** tiene `type` (nombre serial, cadena) y `arguments` (objeto).
- Una **pantalla visible** tiene `host` y `screen` (cadenas), `route` (objeto),
  `description` (cadena opcional), `stateAvailable` (booleano),
  `state` (valor JSON o `null`), `stateShape` (objeto opcional) e `intents` (lista de objetos). Cada intent
  tiene `type` (cadena), `description` (cadena opcional), `inputSchema` (objeto opcional) y `navigatesTo`
  (lista de destinos navegables con `name`, `type` y `description` opcional). Una pantalla excluida solo publica `host` y
  `excluded: true`.
- Un **despacho** tiene `stateAvailable`, `state` y, cuando está disponible, `stateShape`, con los mismos tipos
  que en la pantalla. Cada elemento de `effects` incluye `type` (nombre simple) y, si el efecto es serializable,
  se codifica correctamente y el destino está permitido, `content` con sus campos. `navigation` lista las órdenes.
  El objeto `error` es opcional. Cada orden tiene `status` con uno de estos valores: `applied`, `redirected`,
  `cancelled`, `rejected` o `timed_out`. Puede incluir `viewModel`, `action` y `kind` (cadenas), `route`
  (objeto o `null`) y `error` (objeto). Una orden `timed_out` solo incluye `status`.
- Una **navegación** devuelve `status` con valor `navigated` o `cancelled`.
  Con `navigated` puede incluir `route` (objeto o `null`) o `excluded: true` si el destino está excluido.
- Un **evento de historial** tiene `host`, `cause` y `moment` (cadenas), `from` (ruta o `null`) y `to` (ruta).
  Puede incluir `viewModel` y `action` (cadenas).
- Una **entrada del índice** tiene `id`, `kind`, `module`, `title` y `text` (cadenas), `links` (lista de cadenas)
  y, si la entrada tiene un esquema de entrada, `schema` (objeto).

Por ejemplo, este es el JSON de `kore_dispatch` tras un intent que actualiza el estado y emite un efecto.

```json
{
  "stateAvailable": true,
  "state": { "count": 1 },
  "effects": [{ "type": "CountUpdated", "content": { "count": 1 } }],
  "navigation": []
}
```

Este es el JSON de `kore_navigate` al abrir el destino `note`.

```json
{
  "status": "navigated",
  "route": { "type": "note", "arguments": { "id": 42 } }
}
```

### Errores de navegación y despacho

En Kotlin, `KoreDriverErrorCode.wire` contiene el código que recibe el cliente. El puente observa
`driver.history()` y solo recibe cambios en la lista de navegaciones visibles.

En la app, `KoreDriver.call(name, arguments)` recibe los argumentos como un `JsonElement` que contiene un objeto.
Puede devolver únicamente un campo `error` con dos cadenas, `code` y
`message`. Por ejemplo, si la app no encuentra una ruta al ejecutar `kore_navigate`, devuelve lo siguiente.

```json
{"error":{"code":"unknown_route","message":"The requested route is not registered"}}
```

El puente convierte ese resultado en un error MCP. El cliente recibe `isError: true` y, al decodificar
`content[0].text`, obtiene el objeto interior.

```json
{"code":"unknown_route","message":"The requested route is not registered"}
```

Si los argumentos llegan a la app y una restricción del destino falla, el cliente también recibe
`isError: true`. Por ejemplo, para un identificador que debe ser positivo, el texto decodificado puede ser

```json
{"code":"validation","message":"/id: Must be positive"}
```

En cambio, si `kore_dispatch` devuelve otros campos junto con `error`, el puente conserva el resultado
completo. Con `isError` ausente o en `false`, revisa tanto `error` como las órdenes de `navigation`.

```json
{
  "stateAvailable": false,
  "state": null,
  "effects": [],
  "navigation": [],
  "error": {"code": "execution", "message": "Action failed"}
}
```

### Consultar el proyecto desde un agente

Pide al agente: «Busca Notas en el índice de Kore y explícame el destino que encuentres».
El agente llama a `kore_find` con `{"query":"Notas"}`, elige la entrada de la pantalla y pasa su `id` a
`kore_explain`. Puede usar `kore_spec` para consultar el contrato completo. Las consultas de proyecto funcionan
sin abrir la app. Para generar una feature, pide al agente que ejecute `kore new feature perfil` en la terminal.

### Operar una app depurable

Cuando la app esté conectada, pide al agente que liste las sesiones con `kore_apps` y ubique la pantalla con
`kore_screen`. Para despachar un intent, usa el `app` y el `screen` de esa respuesta, el `type` publicado y los
argumentos en `json` como objeto. Consulta el estado con otra llamada a `kore_screen` después de la acción.

Las operaciones de la app respetan sus guards, las exclusiones del driver y `KoreDriverPolicy`.
Si el catálogo de la sesión omite una herramienta, la CLI devuelve `forbidden`. Denegar el
historial desactiva la captura de navegaciones de la app. Denegar el spec permite publicar
el catálogo y mantiene privado el contenido del spec.
Si se permite `Spec` al conectar, el puente envía el documento completo para la documentación y el índice
del proyecto, incluidas las declaraciones con `driver = false` o que la política oculta a `kore_spec`.

## Archivos, puerto y credencial

El servidor WebSocket escucha en `127.0.0.1`. El puerto fijo por defecto es **37941**.
Si el puerto está ocupado, la CLI lo informa por stderr y reintenta abrirlo en segundo plano.
Las herramientas de proyecto siguen disponibles.
Puedes añadir este bloque a tu `kore.json` y volver a arrancar la CLI y compilar la app.

```json
{
  "mcp": {
    "port": 37941,
    "module": "apps/main"
  }
}
```

`mcp.module` identifica el módulo que genera el spec, relativo a la raíz. Omítelo en proyectos de
`kore init` o con la app en la raíz. El mismo directorio se usa en `kore docs --observed`.
Para el spec del proyecto, la CLI ejecuta `koreSpec` en Gradle. Si la tarea emite
`kore-spec: sin-jvm`, lee `build/kore/kore-spec-captured.json` del módulo, que contiene el spec
capturado al conectar la app. Los fallos de Gradle se informan al cliente.
Los eventos de navegación se agregan a `build/kore/observed.jsonl`. Ejecuta `kore docs --observed`
para incorporarlos a los diagramas.

La CLI y Gradle comparten `~/.kore/mcp/token`. En sistemas con permisos POSIX, el archivo tiene
permisos `0600` y su directorio tiene permisos `0700`. Mantén privados los builds de desarrollo
y sus archivos generados, que contienen la clave del proyecto. En Android el puente, su clave
y el manifiesto de desarrollo quedan limitados a las variantes depurables. Si desarrollas dos
proyectos al mismo tiempo, asigna un puerto distinto a cada uno.
