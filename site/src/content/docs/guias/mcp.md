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

`startKore()` arranca el puente en los targets habilitados: Android, Desktop (JVM) y Web (JS y Wasm).
En iOS no hay puente: las herramientas de proyecto funcionan igual y la app se prueba desde otra
plataforma. En Android el plugin lo incorpora a las
variantes depurables y les añade un manifiesto de desarrollo con permiso de Internet y tráfico
WebSocket local sin TLS. En una app Kotlin Multiplatform con launcher Android separado, aplica el
plugin de Kore al launcher y declara `kore { androidHost("com.ejemplo.app") }` con el paquete de
la app compartida. Llama al `startKore` generado en el `namespace` del launcher. Los proyectos
nuevos generados por `kore init` ya traen ese enlace.

Con `kore.mcp` activo no se empaqueta release en ninguna plataforma. Gradle rechaza las tareas
de distribución pedidas directamente y omite con un aviso las que entran al grafo como
dependencias. Así puedes ejecutar `build` o `assemble` para desarrollo. Una tarea envoltorio
como `releaseAll` tampoco ejecuta las acciones de distribución. El driver puede quedar en las
compilaciones comunes mientras la propiedad esté activa.
Usa `-Pkore.mcp=false` para empaquetar. En Web, abre el servidor de desarrollo desde `localhost`
o `127.0.0.1` para que el navegador habilite Web Crypto, y permite `ws://127.0.0.1:<puerto>` en `connect-src` si configuraste una política CSP.

En Android el puente usa el motor CIO de Ktor e intenta primero `127.0.0.1:<puerto>`. Al arrancar y cada 5 s, `kore mcp`
consulta `adb devices` y aplica `adb reverse tcp:<puerto> tcp:<puerto>` a cada dispositivo nuevo
o reconectado que esté listo. Busca `adb` en `PATH`, luego en `ANDROID_HOME`,
`ANDROID_SDK_ROOT` y el `sdk.dir` de `local.properties` si contiene una ruta absoluta.
La CLI ignora las rutas relativas de `sdk.dir` con un aviso por stderr. El servidor MCP sigue
disponible si falta `adb`. Para conectar un dispositivo físico, activa la depuración
USB, conéctalo a la computadora y autoriza la conexión de depuración en el dispositivo.

Solo en el emulador, si falla la apertura del WebSocket por loopback, el puente prueba
`10.0.2.2`. Android 17 o posterior requiere el permiso de red local en tiempo de ejecución,
`ACCESS_LOCAL_NETWORK`, para acceder a esa dirección. Por eso se prefiere loopback con
`adb reverse`, que funciona sin ese permiso.

## Herramientas

| Herramienta | Argumentos y operación |
|---|---|
| `kore_apps` | Lista sesiones con `id`, `name`, `platform` y `version`. |
| `kore_screen` | Devuelve `app`, las pantallas activas, su estado disponible y los intents por host. |
| `kore_dispatch` | Recibe `app`, `type`, `json`, `screen` y, opcionalmente, `host`. Toma `app` y `screen` de `kore_screen`. |
| `kore_navigate` | Recibe `app`, `type` y `json`. Abre un destino por su nombre serial y pasa por los guards. |
| `kore_back` | Recibe `app` y retrocede en el `host` indicado o en el principal. |
| `kore_history` | Consulta el historial reciente visible a través del driver. |
| `kore_spec` | Lee el spec de la app o el del proyecto. Para recargar el spec del proyecto, usa `refresh: true` con la app apagada. También existe el recurso `kore://spec`. |
| `kore_find` | Busca `query` en el índice del proyecto. Acepta `refresh: true`. |
| `kore_explain` | Lee la entrada del índice con el `id` indicado. |

Con una sola app, puedes omitir `app` en `kore_screen`, `kore_history` y `kore_spec`.
Las mutaciones siempre requieren el ID de sesión. Si la app se reconecta, vuelve a consultar
`kore_screen` para obtener el nuevo ID. Para escoger la sesión del spec, usa la herramienta
`kore_spec`. El recurso `kore://spec` siempre lee el spec del proyecto, igual que `kore docs`.

`kore_find` y `kore_explain` consultan el proyecto aunque haya una app conectada. Leen
`docs/kore/index.jsonl` si existe y, si falta, generan el índice en memoria desde el spec del
proyecto. La CLI reutiliza el spec y el índice mientras sus archivos conserven la misma fecha
de modificación. Usa `refresh: true` tras cambiar los targets o las fuentes que generan el spec.

Las operaciones de la app respetan sus guards, las exclusiones del driver y `KoreDriverPolicy`.
Si el catálogo de la sesión omite una herramienta, la CLI devuelve `forbidden`. Denegar el
historial desactiva la captura de navegaciones de la app. Denegar el spec permite publicar
el catálogo y mantiene privado el contenido del spec.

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

## Protocolo del puente

La app abre el WebSocket en `/`. La CLI envía un `challenge` con un nonce aleatorio. En el protocolo 3, la app
genera su propio nonce y envía `hello` con `project` y una prueba HMAC-SHA256 de
`app|<nonceCli>|<nonceApp>`. La CLI verifica esa prueba y responde `hello_ok` con el ID de
sesión y la prueba de `cli|<nonceApp>|<nonceCli>`. Los nonces y las pruebas se representan
en hexadecimal y las pruebas se comparan en tiempo constante.

Gradle y la CLI calculan `projectId` con los primeros 16 bytes de SHA-256, en hexadecimal minúsculo.
El identificador se calcula con el `basePackage` de `kore.json`, un byte NUL y el campo opcional
`name` del mismo archivo, con una cadena vacía si falta. Dos clones del mismo proyecto comparten
identidad aunque estén en directorios distintos. La entrada se codifica en UTF-8.
Gradle y la CLI derivan la clave de 32 bytes con `HMAC-SHA256(token, "kore-mcp|" + projectId)`,
usando el texto UTF-8 del token local. El plugin incrusta el ID y la clave derivada en el código
de desarrollo. Para las pruebas del saludo se usan los bytes de la clave derivada.

```json
{"type":"challenge","protocol":3,"nonce":"<nonceCli>"}
{"type":"hello","protocol":3,"project":"<projectId>","nonce":"<nonceApp>","proof":"<HMAC de app|nonceCli|nonceApp>","name":"Notas","platform":"desktop","version":"1.0","hasJvm":true}
{"type":"hello_ok","protocol":3,"id":"app-1","proof":"<HMAC de cli|nonceApp|nonceCli>"}
```

Si dos proyectos usan el puerto por defecto `37941`, la CLI rechaza la app del otro proyecto
con `wrong_project` antes de asignar una sesión o persistir datos y registra el rechazo por stderr.
Cuando rechaza un saludo, envía `hello_error` y cierra la conexión. Si la app rechaza la
prueba de la CLI, cierra la conexión y reintenta con espera. Tras verificar la prueba,
la app puede publicar el catálogo, enviar eventos y atender llamadas.

```json
{"type":"hello_error","protocol":3,"error":{"code":"wrong_project","message":"la app pertenece a otro proyecto"}}
{"type":"spec","spec":{"schemaVersion":3,"modules":[]},"tools":[]}
{"type":"spec","error":{"code":"forbidden","message":"Operación denegada por la política del driver"},"tools":[]}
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
