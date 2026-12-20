# CLI de Kore

[English](README.md)

Para instalar la CLI desde el repositorio privado, consulta cómo configurar
`GOPRIVATE`, autenticar Git y descargar los binarios en la [guía de instalación](https://docs.keltam.com/kore/es/reference/cli/#instalar).

Si tu proyecto usa GitHub Packages, guarda `keltam.gpr.user` y `keltam.gpr.token` en
`~/.gradle/gradle.properties`. Cuando `GITHUB_ACTIONS` vale `true`, el proyecto generado usa
`KORE_PACKAGES_USER` y `KORE_PACKAGES_TOKEN` desde el entorno. El workflow de `kore init` pasa
el par desde `vars.KORE_PACKAGES_USER` y `secrets.KORE_PACKAGES_TOKEN`. Consulta la
[configuración de CI](https://docs.keltam.com/kore/es/reference/versions/#configurar-ci).

Para compilar desde un checkout, usa Go 1.26 o posterior. Desde `cli/`, ejecuta `go install ./cmd/kore` o `go build -o kore ./cmd/kore`. Las plantillas
y el wrapper de Gradle se incluyen en el binario.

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

`init` usa el nombre del proyecto como directorio. `--dir` permite indicar la ruta exacta de destino.
`kore init` usa la versión de la CLI como versión de Kore, salvo que indiques `--kore-version`.
Las plantillas de `kore init` y `kore new` requieren Kore 0.3.0 o superior y admiten las versiones preliminares de 0.3.0 y las de desarrollo `0.0.0-*`.
Antes de escribir, `kore new` comprueba que `koreVersion` en `kore.json` coincida con `kore` en la sección
`[versions]` de `gradle/libs.versions.toml`. Si falta esa entrada, usa solo `kore.json`.
`--web` agrega JS y Wasm. La app abre Notes con `KoreNavHost`. Por defecto genera los grafos `Public` y
`Session`, con Notes y `SessionShell` en `Session`. Con `--no-shell`, Notes usa el grafo `com.keltam.kore.navigation.Main`.
La prueba de escritorio de la app comprueba que se muestra Notes al iniciar y corre con `./gradlew build`.

`new screen` agrega una ruta tipada, un composable con `@KoreScreen` y su ViewModel. Sin `--graph`, usa el
grafo común de las pantallas de la feature. Una pantalla que omite el grafo cuenta como el `Main` de Kore.
Si la feature está vacía o mezcla grafos, usa el `Main` de Kore. `--shell` permite
sobrescribir la Shell del grafo en una pantalla y `--description` genera `@Description` en la clase de la ruta.

`new graph` declara un grafo en `navigation/routes`. Sus opciones `--shell` y `--host` reciben claves existentes
en ese módulo. Para objetos anidados, indica el nombre con sus objetos contenedores, como `Graphs.Account`.
Puedes indicar `MainHost` para el host predeterminado. `new shell` crea una clave con el sufijo
`Shell` y un composable con `@KoreShell` en `apps/main`. Para usar un host propio, móntalo en la app con
`KoreNavHost(host = …)`.

Para probar Kore con `./gradlew publishToMavenLocal`, usa
`kore init … --kore-version 0.0.0-local --maven-local`. Con `--maven-local` se omite el workflow de CI.

`--dry-run` muestra el plan. `--json` devuelve `created`, `modified` y `next`, y envía los errores
a stderr como `{"error":"…"}`. `--force` autoriza reemplazar archivos generados, así que revisa el
plan antes de usarlo en archivos que ya editaste. `kore new` localiza el proyecto desde cualquier
subdirectorio mediante `kore.json`. `new feature` exige un nombre que todavía no tenga directorio
ni registros en el proyecto, incluso con `--force`.

Si falla una escritura y Kore detecta cambios ajenos al intentar revertirla, el error enumera las
rutas que dejó intactas. Con `--json`, también aparecen en la lista `rollbackSkipped`.

`new usecase` genera los builders de `--params` y `--result` en el archivo del test, en `commonTest` de `domain`.
Al regenerar con `--force`, solo quedan los builders de los tipos solicitados.

`new screen` genera el test del ViewModel en `commonTest` y el de la pantalla en `desktopTest`.
`new repository` genera un test unitario con Mokkery y otro de integración con el almacén real.
El builder que comparten `data` y `ui` vive en `fixture`. `new api` genera el contrato
`@RemoteDS`, el modelo, el DTO y el mapper. `<X>RemoteDSIntegrationTest` comprueba el GET,
el mapeo y un error HTTP con `fakeHttpClient`. `init` incluye el arranque con Robolectric en `apps/main/src/androidHostTest`.
Ejecuta los tres niveles con `./gradlew desktopTest testAndroidHostTest`.

`new test` regenera el test de un componente generado. Para una clase propia con una anotación
compatible, deja un test ignorado con los pasos correspondientes al tipo. Completa el escenario
con las dependencias de tu clase y quita `@Ignore`. Consulta `kore --help` para ver todos los comandos.

Las pantallas nuevas incluyen un patrón con la feature y el nombre. Puedes cambiarlo
con `kore new screen notes Detail --deep-link "notes/detail/{id}"`. Cada marcador del camino genera
un argumento `String` obligatorio en la ruta. Para conservar el patrón predeterminado,
usa `kore new screen notes Detail --route-args id` y obtén `notes/detail/{id}`.

`kore init` configura el esquema y los App Links con `--link-scheme` y `--link-domains`.
El esquema predeterminado deriva del paquete sustituyendo `_` por `-`. La
[guía de Deep links](../site/src/content/docs/es/guides/deep-links.md) explica la recepción por plataforma.

## Documentar la app

```sh
kore docs
kore docs --check
kore docs --observed=navigation.jsonl
kore docs --spec kore-spec.json --out docs/kore
```

`kore docs` valida el Kore spec v4 y genera `index.md`, una página por feature, diagramas Mermaid,
`llms.txt` e `index.jsonl`. La CLI también lee v2 y v3.
Ejecuta la tarea incremental `koreSpec` del módulo de la app
(`apps/main` en un proyecto creado con `kore init`) y lee la ruta que Gradle informa.
`--spec` permite trabajar desde un archivo sin invocar Gradle.

Versiona `docs/kore`, incluido `.kore-docs.json`, y ejecuta `kore docs --check` en CI.
El check compara el manifiesto y las páginas generadas con el spec actualizado e ignora los
archivos ajenos. Al regenerar, la CLI lista las páginas retiradas que elimina. Usa `--force`
para eliminar una página retirada que cambió o cuyo hash falta en el manifiesto, reemplazar
un archivo ajeno o reconstruir un manifiesto inválido.

`--observed` añade aristas punteadas con la causa y el host. Sin valor, lee
`build/kore/observed.jsonl` del módulo de la app si existe. Cada línea contiene un evento de
`kore_history`.
Las rutas explícitas se resuelven desde el directorio actual. La salida predeterminada se
resuelve desde la raíz del proyecto o desde el directorio actual cuando solo se usa `--spec`.

Si cambia `doc/kore-spec.schema.json`, ejecuta `go generate` en `cli/` para actualizar
la copia del esquema incluida en el binario.

## MCP de desarrollo

Registra el servidor desde la raíz del proyecto con `claude mcp add kore -- kore mcp`.
Usa `kore mcp --dir /path/to/project` para señalar otro directorio. El ejecutable sirve MCP
por stdio y recibe la app depurable por WebSocket en `127.0.0.1:37941`, con el puerto configurable
mediante `mcp.port` en [kore.json](../doc/kore.schema.json). Consulta la
[guía de MCP](../site/src/content/docs/es/guides/mcp.md) para activar la app y consultar las herramientas.
