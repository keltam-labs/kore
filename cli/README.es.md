# CLI de Kore

[English](README.md)

El repositorio `keltam-labs/kore` es público. Puedes instalar la CLI con Go 1.26 o posterior
o descargar los binarios de [GitHub Releases](https://github.com/keltam-labs/kore/releases)
sin autenticarte.

```sh
go install github.com/keltam-labs/kore/cli/cmd/kore@v0.3.0
```

Para descargar el complemento y los artefactos de Maven, usa un token clásico de tu cuenta de GitHub
con el permiso `read:packages`. GitHub Packages lo exige también para paquetes públicos y rechaza
los tokens de grano fino.

Guarda `keltam.gpr.user` y `keltam.gpr.token` en
`~/.gradle/gradle.properties`. Cuando `GITHUB_ACTIONS` vale `true`, el proyecto generado lee
las variables de entorno `KORE_PACKAGES_USER` y `KORE_PACKAGES_TOKEN`. El flujo de CI que crea
`kore init` toma sus valores de `vars.KORE_PACKAGES_USER` y `secrets.KORE_PACKAGES_TOKEN`.
Consulta la [configuración de CI](https://docs.keltam.com/kore/es/reference/versions/#configurar-ci).

Para compilar la CLI desde el código fuente, instala Go 1.26 o posterior y ejecuta
`go install ./cmd/kore` o `go build -o kore ./cmd/kore` en `cli/`. El binario incluye las plantillas
y el wrapper de Gradle.

Con estos comandos puedes crear la app Notes y agregarle una feature de perfil.
Asegúrate de que `kore` esté en tu `PATH`.

```sh
kore init Notes --package com.example.notes --web
cd Notes
kore new feature profile
kore new shell Profile
kore new graph Account --shell SessionShell --host MainHost
kore new screen profile Detail --graph Account --shell ProfileShell
kore new usecase profile Save --params --result
kore new repository profile Profile
kore new datasource profile Cache --local
kore new datasource profile Profile --remote
kore new api profile Profile
kore new test profile DetailViewModel --force
```

Por defecto, `kore init` crea un directorio con el nombre del proyecto y usa la misma versión
de Kore que la CLI. Para elegir otra ruta, usa `--dir`. Para indicar la versión, usa `--kore-version`.

Las plantillas de `kore init` y `kore new` requieren Kore 0.3.0 o posterior. También admiten las
versiones preliminares de 0.3.0 y las de desarrollo `0.0.0-*`. Ambos comandos rechazan versiones
de Kore cuyo número de versión mayor o menor supere el de la CLI. Antes de escribir archivos,
`kore new` comprueba que `koreVersion` en `kore.json` coincida con `kore` en la sección `[versions]`
de `gradle/libs.versions.toml`. Si falta esa entrada en el catálogo, la CLI solo usa `kore.json`.

Con `--web`, la CLI agrega JS y Wasm para el navegador. La app abre Notes con `KoreNavHost`.
Por defecto, `kore init` crea los grafos `Public` y `Session` y asigna Notes a `Session`, que usa
`SessionShell`. Con `--no-shell`, Notes usa el grafo `com.keltam.kore.navigation.Main`.
Al ejecutar `./gradlew build`, la prueba de escritorio comprueba que Notes aparezca al iniciar la app.

`new screen` crea una ruta tipada, un composable con `@KoreScreen` y un ViewModel. Si omites
`--graph`, la CLI usa el grafo que comparten las pantallas de la feature. Para decidir cuál usar,
considera que las pantallas sin grafo explícito pertenecen a `Main`. Si la feature no tiene pantallas
o usa varios grafos, elige `Main`. Con `--shell` puedes cambiar la shell del grafo solo para esa pantalla.
Con `--description` agregas `@Description` a la clase de la ruta.

`new graph` declara un grafo en `navigation/routes`. Usa claves de ese módulo en `--shell` y `--host`.
Si el objeto está anidado, incluye el nombre de los objetos que lo contienen, como en `Graphs.Account`.
Usa `MainHost` para el host predeterminado. Si defines tu propio host, agrega `KoreNavHost` a la app
con `start = …` y `host = …`. El comando `new shell` crea una clave con el sufijo `Shell` en
`navigation/routes` y un composable con `@KoreShell` en `apps/main`.

Para probar una compilación local, ejecuta `./gradlew publishToMavenLocal` en el repositorio de Kore
y luego `kore init … --kore-version 0.0.0-local --maven-local`. Con `--maven-local`, la CLI omite
el flujo de CI.

En `init` y `new`, usa `--dry-run` para revisar los cambios sin escribir archivos. Con `--json`,
la CLI devuelve `created`, `modified` y `next` y envía los errores a stderr como `{"error":"…"}`.
Revisa los cambios antes de usar `--force`, porque puedes sobrescribir archivos que editaste.
Puedes ejecutar `kore new` desde cualquier subdirectorio. La CLI busca `kore.json` en ese directorio
y en los superiores. Aunque uses `--force`, `new feature` rechaza nombres que tengan un directorio
o registros en el proyecto.

Si falla una escritura, la CLI intenta deshacer sus cambios. Si detecta que algún archivo cambió
en el proceso, lo deja intacto e incluye su ruta en el error. Con `--json`, encontrarás esas rutas
en `rollbackSkipped`.

La CLI también genera pruebas y datos de prueba.

- `new usecase` agrega los constructores de datos de prueba para `--params` y `--result` al archivo
  de pruebas de `commonTest` en el módulo `domain`. Con `--force`, solo conserva los de los tipos que pidas.
- `new screen` crea una prueba del ViewModel en `commonTest` y otra de la pantalla en `desktopTest`.
- `new repository` crea una prueba unitaria con Mokkery y otra de integración con el almacén real
  en memoria. El módulo `fixture` contiene el código que comparten `data` y `ui` para crear datos de prueba.
- `new api` genera el contrato `@RemoteDS`, el modelo, el DTO y el mapeador. La prueba
  `<X>RemoteDSIntegrationTest` usa `fakeHttpClient` para verificar la solicitud GET, la conversión
  de los datos y un error HTTP. Configura la URL base de la API en `core/network` antes de llamar al servicio.
- `init` incluye una prueba de arranque con Robolectric en `apps/main/src/androidHostTest`.

Ejecuta las pruebas unitarias, de interfaz y de integración con `./gradlew desktopTest testAndroidHostTest`.

Usa `new test` para regenerar la prueba de un componente que creó la CLI. Si tu clase tiene una
anotación compatible y la escribiste tú, la CLI crea una prueba con `@Ignore` e instrucciones
para ese tipo de clase. Agrega las dependencias de la clase, completa el escenario y quita
`@Ignore`. Para ver todos los comandos, ejecuta `kore --help`.

Por defecto, `new screen` combina los nombres de la feature y de la pantalla para formar el patrón
del enlace profundo. Para definir tu propio patrón, usa
`kore new screen notes Detail --deep-link "notes/detail/{id}"`. Cada marcador agrega un argumento
`String` obligatorio a la ruta. Para añadir un argumento al patrón predeterminado, usa
`kore new screen notes Detail --route-args id`. Ambos ejemplos generan `notes/detail/{id}`.
Elige una sola de estas opciones por pantalla.

Usa `--link-scheme` y `--link-domains` con `kore init` para configurar el esquema y los App Links.
Por defecto, la CLI toma el nombre del paquete y sustituye cada `_` por un `-` para formar el esquema.
La [guía de enlaces profundos](../site/src/content/docs/es/guides/deep-links.md) explica cómo recibe
los enlaces cada plataforma.

## Documentar la app

```sh
kore docs
kore docs --check
kore docs --observed=navigation.jsonl
kore docs --spec kore-spec.json --out docs/kore
```

`kore docs` valida la especificación de Kore con el esquema v4 y genera `index.md`, una página por feature,
diagramas Mermaid, `llms.txt` e `index.jsonl`. Si recibe una especificación v2 o v3, la convierte a v4
en memoria antes de validarla. Por defecto, ejecuta la tarea incremental `koreSpec`
del módulo de la app (`:apps:main:koreSpec` en un proyecto generado) y lee el archivo en la ruta
que indica Gradle. Si la tarea informa que el módulo no tiene un destino JVM, la CLI busca
`build/kore/kore-spec-captured.json` en ese módulo. Para capturar la especificación, conecta la app
depurable a `kore mcp`. Si prefieres leer un archivo sin ejecutar Gradle, usa `--spec`.

Incluye `docs/kore` y su manifiesto `.kore-docs.json` en el control de versiones y ejecuta
`kore docs --check` en CI. El comando compara el manifiesto y los archivos generados con la
especificación actual e ignora los demás archivos. Cuando regeneras la documentación, la CLI indica
qué páginas obsoletas elimina. Usa `--force` para eliminar una página obsoleta que editaste o cuyo
hash falta en el manifiesto, sobrescribir un archivo ajeno o reconstruir un manifiesto inválido.

Con `--observed`, los diagramas muestran la navegación registrada con flechas punteadas que indican
la causa y el host. Cada línea del archivo JSONL debe contener un evento de `kore_history`.
Si omites el nombre del archivo, la CLI lee `build/kore/observed.jsonl` en el módulo de la app
si existe. Las rutas relativas que indiques parten del directorio actual. Por defecto, la CLI escribe
en `docs/kore` a partir de la raíz del proyecto. Si usas `--spec` fuera de un proyecto, escribe en
`docs/kore` a partir del directorio actual.

Si modificas `doc/kore-spec.schema.json`, ejecuta `go generate` en `cli/` para actualizar la copia
del esquema que la CLI incluye en el binario.

## MCP de desarrollo

Desde la raíz del proyecto, registra el servidor con `claude mcp add kore -- kore mcp`.
Para indicar otro directorio, usa `kore mcp --dir /path/to/project`. El servidor se comunica con
el cliente MCP por stdio y acepta conexiones WebSocket de la app depurable en `127.0.0.1:37941`.
Puedes cambiar el puerto con `mcp.port` en [`kore.json`](../doc/kore.schema.json).
Consulta la [guía de MCP](../site/src/content/docs/es/guides/mcp.md) para activar el puente
en la app y explorar las herramientas.
