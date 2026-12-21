---
title: MCP de desarrollo
description: Consulta el proyecto y controla una app depurable desde un cliente MCP.
---

Con `kore mcp` puedes consultar la especificación de Kore y buscar entradas en el índice del proyecto.
Si conectas una app depurable con el puente habilitado, también puedes consultar las pantallas activas,
despachar intents y navegar con el driver.

## Conectar el proyecto y la app

1. Instala la versión de la CLI que corresponda a la versión de Kore de tu app. Registra el servidor
   en Claude Code desde la raíz del proyecto, donde está `kore.json`.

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

`startKore()` inicia el puente en Android, Desktop (JVM) y Web (JS y Wasm) si lo habilitas. En iOS
puedes usar las herramientas del proyecto, pero no hay puente. Para controlar la app, ejecútala en
otra plataforma.

En Android, el complemento de Gradle incluye el puente en las variantes depurables. También agrega
un manifiesto de desarrollo que permite el acceso a Internet y el tráfico WebSocket local sin TLS.
Si tu app Kotlin Multiplatform tiene un módulo de inicio independiente para Android, aplica el
complemento de Kore a ese módulo. Declara `kore { androidHost(sharedPackage = "com.ejemplo.app") }`
con el paquete de la app compartida y llama a la función `startKore` que se genera en el `namespace`
del módulo de inicio. La plantilla de `kore init` incluye esta configuración.

Para empaquetar una versión de distribución, desactiva el puente con `-Pkore.mcp=false`.
Con `kore.mcp` activo, Gradle rechaza las tareas de distribución que pidas directamente en cualquier
plataforma. Si `build`, `assemble` o una tarea como `releaseAll` dependen de ellas, Gradle emite un
aviso y omite las tareas de distribución. Puedes seguir compilando para desarrollo. Mientras la opción
esté activa, las compilaciones comunes pueden incluir el driver.

En Web, abre el servidor de desarrollo desde `localhost` o `127.0.0.1` para que el navegador habilite
Web Crypto. Si configuraste una política CSP, permite `ws://127.0.0.1:<puerto>` en `connect-src`.

En Android el puente intenta conectarse primero a `127.0.0.1:<puerto>`.
`kore mcp` configura `adb reverse tcp:<puerto> tcp:<puerto>` para cada dispositivo nuevo o reconectado
que esté listo. Busca `adb` en `PATH`, luego en `ANDROID_HOME`,
`ANDROID_SDK_ROOT` y el `sdk.dir` de `local.properties` si contiene una ruta absoluta.
La CLI ignora las rutas relativas de `sdk.dir` con un aviso por stderr. El servidor MCP sigue
disponible si falta `adb`. Para conectar un dispositivo físico, activa la depuración
USB, conéctalo a la computadora y autoriza la conexión de depuración en el dispositivo.

Si falla la conexión WebSocket por la interfaz local en el emulador, el puente también prueba
`10.0.2.2`. En Android 17 y versiones posteriores, el acceso a esa dirección puede requerir el permiso
`ACCESS_LOCAL_NETWORK` en tiempo de ejecución, según el nivel de API al que apunte tu app.
Conviene usar `127.0.0.1` con `adb reverse` porque funciona sin ese permiso.

## Herramientas

Los argumentos se pasan como un objeto JSON. Los campos entre paréntesis son opcionales.
`app`, `host`, `screen`, `type`, `to`, `query` e `id` son cadenas, `json` es un objeto y `refresh` es booleano.

| Herramienta | Entrada | Salida JSON |
|---|---|---|
| `kore_apps` | `{}` | Lista de sesiones. `id`, `name`, `platform` y `version` son cadenas. |
| `kore_screen` | (`app`) | Objeto con `app` (cadena) y `screens` (lista de pantallas). |
| `kore_dispatch` | `app`, `type`, `json`, `screen`, (`host`) | Objeto con el estado, los efectos y la navegación. |
| `kore_route` | `to`, (`app`, `host`) | Indica si puedes navegar directamente, qué argumentos necesitas en ese caso y qué secuencia de intents lleva al destino. |
| `kore_navigate` | `app`, `type`, `json` | Objeto de navegación al destino con nombre serial `type`. |
| `kore_back` | `app`, (`host`) | Objeto de navegación. Sin `host`, retrocede en el host principal. |
| `kore_history` | (`app`) | Lista de eventos de navegación. |
| `kore_spec` | (`app`, `refresh`) | Objeto de la especificación con `schemaVersion` (entero) y `modules` (lista de objetos). |
| `kore_find` | `query`, (`refresh`) | Lista de entradas del índice que coinciden en ID, título o texto. |
| `kore_explain` | `id` | Objeto con la entrada del índice. Devuelve un error MCP si el ID es desconocido. |

### Elegir la sesión

- **Sin apps.** Omite `app` en `kore_spec` para consultar la especificación del proyecto. `kore_screen`, `kore_route` y
  `kore_history` devuelven `no app connected` si el puente está disponible.
- **Una app.** Puedes omitir `app` en `kore_screen`, `kore_route`, `kore_history` y `kore_spec`. Usan la sesión conectada.
- **Varias apps.** Pasa el ID de sesión en `app` para esas cuatro herramientas. Obtén el ID con `kore_apps`.

`kore_dispatch`, `kore_navigate` y `kore_back` siempre requieren `app`. Si la app se reconecta, vuelve a llamar a
`kore_apps`. El recurso `kore://spec` devuelve en JSON la misma especificación del proyecto que lee `kore docs`.

`kore_find` y `kore_explain` consultan el proyecto aunque haya una app conectada. Si existe
`docs/kore/index.jsonl`, leen ese archivo. En caso contrario, usan la especificación del proyecto.
La CLI puede reutilizar la especificación y el índice entre consultas.

Usa `"refresh": true` en `kore_find` para recargar el índice. Para volver a leer la especificación
del proyecto desde el disco, usa esa opción en `kore_spec` sin apps conectadas. Cuando hay una app
conectada, el driver filtra la respuesta de `kore_spec` en cada consulta, con o sin `refresh`.

En el esquema de `kore_navigate` que publica la app, `type.enum` contiene los destinos navegables.
`type.description` lista cada destino en una línea como `nombre serial: descripción` o solo con su nombre serial.

### Campos de las respuestas

La CLI devuelve el JSON serializado en `content[0].text`, con `content[0].type` igual a `text`.
Comprueba primero `isError`. Si vale `true`, el texto contiene un objeto con `code` y `message` para los
errores del puente. Otros fallos, como el rechazo de argumentos por la CLI, pueden llegar como texto simple.

- Una **ruta** tiene `type` (nombre serial, cadena) y `arguments` (objeto).
- Una **consulta de destino** (`kore_route`) devuelve `to` (nombre serial), `direct` (booleano) y `path`.
  Si `direct` vale `true`, `inputSchema` describe los argumentos del destino. Cada paso de `path` contiene
  cuatro cadenas, `host`, `screen`, `intent` y `to`. Una lista vacía indica que estás en el destino.
  `null` indica que el driver no encontró un recorrido que puedas seguir. En cada paso, `screen` es el
  nombre serial de la ruta. Consulta `kore_screen` en ese host para obtener el ID de instancia que
  necesitas para despachar el intent.
- Una **pantalla visible** tiene `host` y `screen` (cadenas), `route` (objeto),
  `description` (cadena opcional), `stateAvailable` (booleano),
  `state` (valor JSON o `null`), `stateShape` (objeto opcional) e `intents` (lista de objetos). Cada intent
  tiene `type` (cadena), `description` (cadena opcional), `inputSchema` (objeto opcional) y `navigatesTo`
  (lista de destinos navegables con `name`, `type` y `description` opcional). Una pantalla excluida solo publica `host` y
  `excluded: true`.
- Un **despacho** tiene `stateAvailable`, `state` y, cuando está disponible, `stateShape`, con los mismos tipos
  que en la pantalla. Cada elemento de `effects` incluye `type` (nombre simple) y, si el efecto es serializable,
  se codifica correctamente y el destino está permitido, `content` con sus campos. `navigation` lista las órdenes.
  El objeto `error` es opcional. El campo `status` de cada orden puede valer `applied`, `redirected`,
  `cancelled`, `rejected` o `timed_out`. Puede incluir `viewModel`, `action` y `kind` (cadenas), `route`
  (objeto o `null`) y `error` (objeto). Una orden `timed_out` solo incluye `status`.
- Una **navegación** devuelve `status` con valor `navigated` o `cancelled`.
  Con `navigated` puede incluir `route` (objeto o `null`) o `excluded: true` si el destino está excluido.
- Un **evento de historial** tiene `host`, `cause` y `moment` (cadenas), `from` (ruta o `null`) y `to` (ruta).
  Puede incluir `viewModel` y `action` (cadenas).
- Una **entrada del índice** tiene `id`, `kind`, `module`, `title` y `text` (cadenas), `links` (lista de cadenas)
  y, cuando corresponde, `schema` (objeto con el esquema de entrada).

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

Si la app recibe los argumentos y alguno incumple una restricción del destino, el cliente también
recibe `isError: true`. Este ejemplo muestra el error para un identificador que debe ser positivo.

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

Prueba con «Busca Notas en el índice de Kore y explícame el destino que encuentres».
El agente llama a `kore_find` con `{"query":"Notas"}`, elige la entrada de la pantalla y pasa su `id` a
`kore_explain`. Sin una app conectada, puede consultar el contrato completo del proyecto con `kore_spec`.
Si hay una app conectada, `kore_spec` consulta la app. Para leer la especificación del proyecto en ese
caso, usa el recurso `kore://spec`. Para generar una feature, pídele al agente que ejecute
`kore new feature perfil` en la terminal.

### Operar una app depurable

Pídele al agente que consulte las sesiones con `kore_apps` y llame a `kore_screen` para la sesión que
te interesa. Para usar `kore_dispatch`, copia `app` de la raíz de la respuesta y los valores de `host`
y `screen` de la entrada correspondiente en `screens`. Elige el `type` de la lista `intents` de esa
pantalla y pasa los argumentos como un objeto en `json`. Vuelve a llamar a `kore_screen` para comprobar
el resultado.

La app aplica sus guards, las exclusiones del driver y `KoreDriverPolicy`. Si la herramienta no figura
en el catálogo de la sesión, la CLI devuelve `forbidden`. Si deniegas `History`, el puente deja de
registrar eventos de navegación. Si deniegas `Spec` al conectar la app, el puente puede enviar el
catálogo sin incluir la especificación. Las herramientas del proyecto aún pueden leer archivos del disco.

Si permites `Spec` al conectar la app, el puente envía el documento completo para generar la documentación
y el índice del proyecto. Esto incluye las declaraciones con `driver = false` y las que la política
oculta en las respuestas de `kore_spec`.

## Archivos, puerto y credencial

El servidor WebSocket escucha en `127.0.0.1`. El puerto fijo por defecto es **37941**.
Si el puerto está ocupado, la CLI lo informa por stderr y reintenta abrirlo en segundo plano.
Las herramientas de proyecto siguen disponibles.
Para cambiar la configuración, agrega este bloque a `kore.json`, reinicia la CLI y vuelve a compilar la app.

```json
{
  "mcp": {
    "port": 37941,
    "module": "apps/main"
  }
}
```

En `mcp.module`, indica la ruta del módulo que genera la especificación, relativa a la raíz del proyecto.
Omite el campo si creaste el proyecto con `kore init` o si la app está en la raíz. `kore docs --observed`
usa el mismo directorio.

Para obtener la especificación del proyecto, la CLI ejecuta la tarea `koreSpec` de Gradle. Si la tarea
emite `kore-spec: sin-jvm`, la CLI lee `build/kore/kore-spec-captured.json` en ese módulo. El archivo
contiene la especificación que el puente capturó al conectar la app. Si Gradle falla, la CLI informa
al cliente. La CLI guarda los eventos de navegación en `build/kore/observed.jsonl`. Ejecuta
`kore docs --observed` para incluirlos en los diagramas.

La CLI y Gradle comparten `~/.kore/mcp/token`. En sistemas con permisos POSIX, el archivo tiene
permisos `0600` y su directorio tiene permisos `0700`. Mantén privados los builds de desarrollo
y sus archivos generados, que contienen la clave del proyecto. En Android el puente, su clave
y el manifiesto de desarrollo quedan limitados a las variantes depurables. Si desarrollas dos
proyectos al mismo tiempo, asigna un puerto distinto a cada uno.
