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
   `kore_screen`. Si la CLI arranca después de la app, el puente reintenta con una espera de
   250 ms que se duplica hasta 8 s.

`startKore()` arranca el puente en los targets habilitados. En Android el plugin lo incorpora a las
variantes depurables y les añade un manifiesto de desarrollo con permiso de Internet y tráfico
WebSocket local sin TLS. En una app Kotlin Multiplatform con launcher Android separado, aplica el
plugin de Kore al launcher y declara `kore { androidHost("com.ejemplo.app") }` con el paquete de
la app compartida. Llama al `startKore` generado en el `namespace` del launcher. Los proyectos
nuevos generados por `kore init` ya traen ese enlace.

En Desktop y Web, deja desactivada la opción al publicar. En Web carga el build desde el servidor HTTP
local de desarrollo y permite `ws://127.0.0.1:<puerto>` en `connect-src` si configuraste una política CSP.
En el emulador Android el destino es `10.0.2.2`. Kore reconoce el emulador por el hardware
`goldfish` o `ranchu` o el prefijo `generic` de `Build.FINGERPRINT`. Un dispositivo físico usa
`127.0.0.1`, con el puerto redirigido mediante `adb reverse` si la CLI corre en la computadora.

## Herramientas

| Herramienta | Argumentos y operación |
|---|---|
| `kore_apps` | Lista sesiones con `id`, `name`, `platform` y `version`. |
| `kore_screen` | Consulta pantallas activas, introspección de estado e intents por host. |
| `kore_dispatch` | Recibe `type`, `json`, `screen` y, opcionalmente, `host`. Toma `screen` de `kore_screen`. |
| `kore_navigate` | Recibe `type` y `json`. Abre un destino por su nombre serial y pasa por los guards. |
| `kore_back` | Retrocede en el `host` indicado o en el principal. |
| `kore_history` | Consulta el historial reciente visible a través del driver. |
| `kore_spec` | Lee el spec de la app o el del proyecto. También existe el recurso `kore://spec`. |
| `kore_find` | Busca `query` en el índice de documentación. |
| `kore_explain` | Lee la entrada del índice con el `id` indicado. |

Con una sola app, puedes omitir `app`. Si hay varias, pasa el `id` de la sesión como `app` en
las herramientas del driver y en `kore_spec`. Para escoger la sesión del spec usa la herramienta.
Con la app apagada, `kore_spec` y el recurso leen el mismo archivo que `kore docs`.
Las búsquedas usan `docs/kore/index.jsonl` si existe y generan el índice en memoria cuando falta.
Las operaciones de la app respetan sus guards, las exclusiones del driver y `KoreDriverPolicy`.

## Archivos, puerto y credencial

El servidor WebSocket escucha en `127.0.0.1`. El puerto fijo por defecto es **37941**.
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
Si la app carece de target JVM, la CLI guarda el spec recibido en `build/kore/kore-spec.json` de ese módulo.
Los eventos de navegación se agregan a `build/kore/observed.jsonl`. Ejecuta `kore docs --observed`
para incorporarlos a los diagramas.

La CLI y Gradle comparten `~/.kore/mcp/token`. El archivo tiene permisos `0600` y su directorio
tiene permisos `0700`. El puente de debug lleva la credencial en código generado. Mantén privados
los builds de desarrollo y sus archivos generados. En Android la variante release queda sin el puente,
el token y el manifiesto de desarrollo. Si desarrollas dos proyectos al mismo tiempo, asigna un puerto
distinto a cada uno.

## Protocolo del puente

La app abre el WebSocket en `/` y envía `hello`. La CLI confirma la versión y devuelve un ID de
sesión. Al rechazar el saludo, responde con `hello_error`, el objeto `error` y cierra la conexión.

```json
{"type":"hello","protocol":1,"token":"<token local>","name":"Notas","platform":"desktop","version":"1.0","hasJvm":true}
{"type":"hello_ok","protocol":1,"id":"1"}
{"type":"hello_error","protocol":1,"error":{"code":"unsupported_protocol","message":"se requiere hello con protocol 1"}}
```

Tras el saludo, la app envía un evento `spec` con el spec v2 y las herramientas publicadas por el
driver. Por ejemplo, una app sin módulos declarados puede publicar este spec.

```json
{"type":"spec","spec":{"schemaVersion":2,"modules":[]},"tools":[]}
```

Cada llamada contiene un ID que la app devuelve en su respuesta. El plazo de ejecución
en la app es de 30 s y la CLI deja de esperar tras 35 s. Al desconectarse una sesión se liberan sus llamadas.

```json
{"id":"2","name":"kore_back","arguments":{"host":"main"}}
{"id":"2","result":{"status":"navigated"}}
{"id":"3","error":{"code":"invalid_arguments","message":"Los argumentos no coinciden con el esquema de la herramienta"}}
```

Cada evento `navigation` lleva un registro con el mismo formato que `kore_history`. La CLI agrega
solo el objeto `event` al JSONL.

```json
{"type":"navigation","event":{"host":"main","from":null,"to":{"type":"com.ejemplo.Notas","arguments":{}},"cause":"External","moment":"2026-12-07T12:00:00Z"}}
```
