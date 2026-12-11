# Plan de la 0.9.0. Red y coordinación

La 0.9.0 incorpora resultados tipados con `Output<T, E>` y pone los repositorios en cola por defecto.
Kore genera fuentes de datos remotas sobre Ktor, traduce los fallos de red e infiere los mappers al
compilar. La integración con Ktorfit sale de Kore.

## Estado

Propuesto

| Fase | Estado |
|---|---|
| 1. Resultado tipado | Hecha |
| 2. Colas por clave | Hecha |
| 3. Repositorios en cola | Hecha |
| 4. Base de red | Hecha |
| 5. Fuentes de datos remotas | Hecha |
| 6. Salida de Ktorfit | Hecha |
| 7. Documentación y release | Hecha |

## Decisiones tomadas

### Tres módulos (B1)

- `kore-output` usa solo la biblioteca estándar y se publica para todos los targets. Define
  `Output<out T, out E>` como tipo sellado con `Success(data)` y `Failure(error)`. La app define
  sus errores de dominio y puede usarlos en las firmas de sus repositorios.
- `kore-sync` tiene corrutinas como única dependencia funcional de coordinación. Contiene las
  colas y sus anotaciones. El plugin lo instala en todos los módulos donde configura
  el procesador. Su módulo registra las colas en Koin (B2).
- `kore-networking` usa Ktor Client, kotlinx.serialization y `kore-output`. Contiene
  `NetworkError`, `NetworkOutput<T>`, `safeApiCall`, `NetworkErrorMapper` y `@HttpClientInstance`.
  La fase 5 añade `@DtoMapper` y las anotaciones HTTP.
  Va en data. El dominio queda libre de Ktor.

`Output` ofrece `isSuccess()` e `isFailure()` con contratos, `onSuccess`, `onFailure` y
`onFailure(Subtipo::class)` para reaccionar solo al subtipo de error indicado sin perder el tipo al encadenar. Incluye `map`,
`mapFailure`, `mapEach` para `Output<List<T>, E>`, `flatMap`, `fold`, `getOrNull`,
`errorOrNull` y `toUnit`.

El plugin instala `kore-output` en domain, data y presentación mediante la configuración
`configurations.runtime`. La instalación va en el bloque de dependencias base de
[`KorePlugin.kt:165`](../kore-gradle-plugin/src/main/kotlin/com/gucodero/kore/gradle/KorePlugin.kt#L165).
Ahí Domain y Navigation reciben hoy `kore-annotations` directamente y las demás capas
reciben `kore`, que expone esas anotaciones.

### Colas por clave (B2)

Cada clave tiene un `Mutex` justo. Las llamadas con la misma clave corren una detrás de otra
en orden de llegada. Las de claves distintas pueden avanzar en paralelo. Cada llamada obtiene
su propio resultado y cada implementación gestiona su caché.

La espera es cancelable. La cola libera el cerrojo al salir del bloque y propaga las excepciones.
El cerrojo es no reentrante. El módulo Koin de `kore-sync` registra las colas en un `single`.
La cola es pública con `@KoreInternalApi` para que el código generado pueda usarla. Las claves
requieren igualdad estructural y cada entrada se elimina cuando termina la última llamada
activa o en espera.

### Repositorios en cola (B3)

Toda función `suspend` de la interfaz de un `@Repository`, incluidas las heredadas, nace en cola
si no devuelve `Flow` o un subtipo. Las demás funciones pasan directo, sin aviso.
Las extensiones miembro, las funciones con parámetros de contexto y las firmas con tipos
`T & Any` no se pueden envolver y requieren `@Concurrent`.

Kore genera `XRepositoryQueued(impl, queues) : XRepository by impl` en el paquete de la
implementación. El envoltorio es `internal` y sobrescribe las funciones en cola.
Koin registra el envoltorio como `factory` de la interfaz del dominio. Las instancias
del repositorio comparten las colas del `single`.

```kotlin
factory<NotesRepository> {
    NotesRepositoryQueued(NotesRepositoryImpl(remote = get()), get())
}
```

Kore genera la clave al compilar a partir de la interfaz calificada, el nombre de la función
y los tipos de parámetros. Así distingue sobrecargas. Un ejemplo es
`com.app.notes.NotesRepository#sync()`.

- `@Concurrent` en una función la saca de la cola. En la clase, saca todas sus funciones.
- `@QueueKey` añade a la clave el valor del argumento. Varios argumentos anotados forman
  una lista con la base de la clave y los valores en el orden de la firma. Con `save(@QueueKey id: String, …)`,
  `save("1")` y `save("2")` pueden correr en paralelo. Dos llamadas a `save("1")` esperan su
  turno. Kore acepta primitivos, `String`, enums, clases `data` y `value`, y `data object`, también nullables.
- `@SharedQueue(Marker::class)` hace que las funciones que nombran la misma clase marcadora
  compartan cola. Crear, editar y borrar pueden así esperar su turno en la misma cola.
  La clase marcadora suele ser un `object` privado del archivo. En una misma compilación,
  las funciones con el mismo marcador deben usar la misma cantidad y los mismos tipos de
  parámetros `@QueueKey` en el mismo orden, o ninguna clave.

Las anotaciones van en `XRepositoryImpl` y sus funciones o parámetros, según corresponda.
La interfaz del dominio queda libre de esas anotaciones. Las claves se generan a partir de
símbolos y argumentos. La app no dispone de una API pública para definir sus propias claves.

El compilador rechaza las anotaciones de cola fuera de un `@Repository`. Rechaza
`@QueueKey` y `@SharedQueue` en funciones que devuelven `Flow`, no son `suspend` o
quedan fuera de la cola por `@Concurrent`. También rechaza `@QueueKey` en un tipo
sin igualdad estructural y `@Concurrent` en una función que ya pasa directo por su firma o por la clase.
Si no quedan funciones en cola, Koin crea directamente la implementación. Si quedan, el
módulo generado incluye `koreSyncModule`. Koin aplana los módulos incluidos en un conjunto.
El plugin instala `kore-sync` donde configura KSP, porque el procesador admite repositorios
en todas las capas y en módulos sin capa.

### Fuentes de datos remotas sobre Ktor (B4)

La interfaz `<Base>RemoteDS` lleva `@RemoteDS` y reúne el contrato HTTP y el data source.
Kore genera `internal class <Base>RemoteDSImpl(client: HttpClient, errorMapper: NetworkErrorMapper?)`
sobre Ktor y la registra
en Koin como `factory` de la interfaz, por ejemplo `factory<NotesRemoteDS>`. Para interfaces
anidadas, une los nombres simples con guiones bajos.
En una clase, `@RemoteDS` conserva su comportamiento actual. La app escribe la implementación
para casos como websockets y SDKs de terceros.

La fase 4 añade `networking()` al plugin para instalar `kore-networking`. En la fase 6
Kore retira `ktorfit()`, `kore-ktorfit`, `@Api`, `@KtorfitInstance`, `@KtorfitManifest` y la interfaz intermedia.

```kotlin
@RemoteDS
interface NotesRemoteDS {
    @Get("notes")
    suspend fun notes(): NetworkOutput<List<Note>>
}
```

`@Get`, `@Post`, `@Put`, `@Patch` y `@Delete` reciben una ruta relativa sin `/` inicial, con
`{placeholders}`. `@Path("name")` enlaza un segmento. `@Query("name")` omite valores
nulos y repite el parámetro para cualquier `Iterable`. `@Header("name")` agrega una cabecera
dinámica cuando tiene valor. Las tres anotaciones toman el nombre del parámetro de Kotlin
si el argumento queda vacío. `@Headers("A: b", …)` declara cabeceras fijas en la función. `@Body` usa el JSON de
ContentNegotiation del cliente. `@Url` recibe una URL completa dinámica.
Multipart, formularios y streaming quedan fuera de la 0.9.0.

Cada función abstracta de la interfaz es `suspend`, lleva una sola anotación de método HTTP
y devuelve `NetworkOutput<T>`, alias de `Output<T, NetworkError>`. Las funciones con
implementación se heredan como helpers. El compilador
rechaza cualquier otra firma. Si la interfaz tiene funciones HTTP y al módulo le falta
`kore-networking`, el diagnóstico indica que se active `networking()` en el plugin.
También señala placeholders sin `@Path`, `@Path` sin placeholder, dos `@Body`,
`@Body` en GET o DELETE, parámetros sin anotación, propiedades en el contrato,
cabeceras fijas mal formadas y el uso simultáneo de `@Url` y una ruta.

`@HttpClientInstance(name: String = "")` marca una función de primer nivel que devuelve
`HttpClient`. Kore la registra como `single<HttpClient>`. El nombre vacío usa el cliente
sin calificador. Un nombre explícito usa `named(name)`. La interfaz elige ese cliente
con una constante, como en `@RemoteDS(client = STATUS_CLIENT)`.
Las pistas y los manifiestos llevan el requisito, con o sin nombre, a la validación de la app.
La app configura la URL base y plugins como ContentNegotiation, auth y logging en el cliente.

### Mappers con `@DtoMapper` (B5)

Un mapper es una función de extensión anotada. El receptor es el tipo que recibe la
función y el retorno es el tipo mapeado. Kore lo infiere al compilar sin marcas en el
data source.

```kotlin
@DtoMapper
fun NoteDto.toNote(): Note = Note(id, text)

@DtoMapper
fun NewNote.toNewNoteDto(): NewNoteDto = NewNoteDto(text)
```

- **Respuesta.** Para `NetworkOutput<T>`, Kore busca mappers cuyo retorno es `T`
  y cuyo receptor es serializable. Decodifica el receptor y aplica el mapper si
  encuentra uno. Para `List<T>`, el mapper de la lista completa tiene prioridad
  sobre el de cada elemento. La coincidencia conserva los argumentos de tipo. Para
  `Page<Note>`, Kore decodifica `PageDto<NoteDto>` si es el receptor del mapper.
  `Unit` no lee el cuerpo.
- **Cuerpo.** Para `@Body`, Kore busca mappers cuyo receptor coincide con el tipo
  del parámetro y cuyo retorno es serializable. Si encuentra uno, envía su retorno.
- **Prioridad.** Un mapper compatible se aplica aunque el tipo declarado sea
  serializable. Sin candidatos, Kore exige que el tipo declarado sea serializable y
  lo usa directamente. Si varios coinciden en la misma búsqueda, enumera las candidatas.
- **Nulabilidad.** Kore busca el mapper por el tipo no nulo y lo aplica con `?.let`.
  El cuerpo nulo viaja como JSON `null`.

Kore admite `@Serializable` con argumentos serializables, enums, primitivos y
colecciones `List`, `Set` y `Map` con argumentos serializables. Para los cuerpos y
respuestas `String` y `ByteArray`, ContentNegotiation procesa un árbol JSON como
cadena y arreglo de bytes. El compilador exige una extensión de primer nivel,
pública o `internal`, sin parámetros de valor, de tipo ni de contexto, sin `suspend`
y con el nombre `to<NombreSimpleDelRetorno>`. Ante una ambigüedad, enumera las candidatas.

Kore busca mappers solo en el módulo del data source. Los DTO y sus mappers viven
en el módulo de datos de la feature. El procesador declara que el archivo generado
es agregador y depende de los archivos de la interfaz y los mappers usados. Esto incluye
la incorporación de un mapper que antes no existía.

El mapper corre dentro de `safeApiCall`. Si lanza una excepción, el resultado es
`NetworkError.Serialization`, con la regla de cancelación de B6. Un mapeo que requiere
una dependencia se resuelve en el repositorio. Los mappers son funciones y se llaman
directamente, sin inyección.

### Resultado y fallos de red (B6)

```kotlin
suspend fun <T> safeApiCall(block: suspend () -> T): NetworkOutput<T>
suspend fun <T> safeApiCall(mapper: NetworkErrorMapper?, block: suspend () -> T): NetworkOutput<T>
fun HttpResponse.requireSuccess(): HttpResponse
inline fun <reified T> NetworkError.Http.decodeBody(json: Json = Json): T?
```

`safeApiCall` es público para llamadas manuales. Una respuesta 2xx produce `Success`.
Para conservar la firma genérica, la llamada obtiene y valida el `HttpResponse` con `requireSuccess()` dentro
del bloque, antes de decodificarlo. La generación incluye esa comprobación y
`safeApiCall` traduce también las excepciones de respuesta que produce `expectSuccess`.
Una llamada manual con `expectSuccess = false` aplica la misma comprobación explícita.

`NetworkError` es sellado y distingue cuatro casos.

- `Http(code: Int, body: String, headers: Map<String, List<String>>)` representa un
  estado fuera de 2xx con o sin `expectSuccess`. Si falla la lectura del cuerpo, usa
  texto vacío. `decodeBody` intenta leer el JSON de error del backend.
- `Connectivity(cause: Throwable, isTimeout: Boolean)` representa fallos de red.
  `HttpRequestTimeoutException`, `ConnectTimeoutException` y `SocketTimeoutException`
  marcan `isTimeout = true`. También cuentan `IOException` y los fallos de red propios
  de cada plataforma, incluido el motor JS, cuando aparecen en la cadena de causas.
- `Serialization(cause: Throwable)` representa un fallo de decodificación o de mapeo.
- `Unexpected(cause: Throwable)` conserva cualquier otra `Exception`.

`CancellationException` se relanza siempre, incluida la cancelación al leer el cuerpo.
Los `Error` se propagan. En JS y Wasm, el envoltorio de rechazo de `fetch`
que usa Ktor se trata como fallo de conectividad. Los contratos JSON de error, el token vencido y la sesión
son decisiones de la app. El repositorio puede traducirlos con `mapFailure`. También
puede registrar un `NetworkErrorMapper` opcional en Koin para que el código generado
lo pase a `safeApiCall(mapper) { … }`. La sobrecarga llama a `NetworkErrorMapper.map`
una vez por fallo y propaga cualquier excepción del mapper. `Http` ya contiene las cabeceras, incluido el
identificador de traza si el servidor lo envía.

### Una sola ronda de generación (B7)

`KoreProcessor` ya procesa una sola vez mediante el guard `processed`.
`RepositoryResolver` conserva la convención de nombre, la comprobación de la interfaz
directa y los parámetros del constructor. Recoge las funciones en cola y sus claves
para el generador de envoltorios. El compilador revisa también los símbolos con
`@Concurrent`, `@QueueKey` y `@SharedQueue` para detectar usos fuera de un repositorio.

`DataSourceResolver` reconoce las anotaciones con la meta-anotación `@DataSource`,
valida el sufijo y registra la clase con una fábrica de constructor. Esa ruta se
conserva para clases escritas a mano. Un resolver separado valida las interfaces
`@RemoteDS` y entrega el contrato HTTP y los mappers al generador de `RemoteDSImpl`.
El compilador resuelve también las funciones `@HttpClientInstance`.

`KoinModuleGenerator` usa los modelos de la misma ronda. Registra las fábricas con
envoltorio, las fábricas de interfaces remotas y los `single<HttpClient>`. El módulo de
`kore-sync` entra una vez en el conjunto que carga la app. En la fase 6 salen los registros de
Ktorfit con `single<Ktorfit>` y `create<Interfaz>()`, sus datos en los manifiestos
y la resolución de `KtorfitResolver`.

Los registros referencian directamente las implementaciones generadas. El spec de
pantallas y el MCP conservan su alcance actual.

### CLI, muestra y pruebas (B8)

`kore-test` agrega `fakeHttpClient { … }` sobre `MockEngine` para probar data sources
remotos sin red. Conserva las ayudas de pruebas de ViewModels.

`kore new api <feature> <Nombre>` habilita `networking()` en data y genera la interfaz
`<Nombre>RemoteDS` con `@RemoteDS`, el DTO, un `@DtoMapper` y una prueba con
`fakeHttpClient`. `kore new repository` conserva el comando y sus archivos. Su plantilla puede usar `Output`.

En Desktop, `core/network` configura dos clientes Ktor con `expectSuccess = true`, uno
por defecto y otro llamado `status`. Notas y Estado declaran interfaces `@RemoteDS`.
Notas usa `@DtoMapper` y envía un cuerpo JSON al dar de alta una nota.
[`FakeServer.kt`](../samples/desktop/app/src/main/kotlin/com/gucodero/kore/sample/app/FakeServer.kt)
lee el cuerpo JSON. El repositorio de Notas usa `@Concurrent` en la lectura y comparte
la cola de altas y bajas con `@SharedQueue`.

## Fases

Cada fase tiene una rama basada en `main` y un PR que pasa `./gradlew build`. Las
fases dependientes parten de `main` después de integrar sus requisitos. Los checks de
consumo usan artefactos publicados en un repositorio Maven local, según el patrón
de `.github/scripts/`, sin sustituir la dependencia por un proyecto del build.

### 1. Resultado tipado

- **Entregable.** `kore-output` publicable e instalación por capa.
- **Archivos.** `kore-output/`, `settings.gradle.kts` y `kore-gradle-plugin/`.
- **Verificación.** Pruebas comunes de contratos, transformaciones y acceso a valores.
  Build y consumidor de los artefactos publicados que usa `Output` en domain, data y UI.

### 2. Colas por clave

- **Entregable.** Cola por clave y módulo Koin de `kore-sync`.
- **Archivos.** `kore-sync/`, `settings.gradle.kts` y `kore-gradle-plugin/`.
- **Verificación.** Pruebas del orden de solicitud de turno por clave, cancelación en espera y claves compartidas.
  Comprobar el paralelismo entre claves, la liberación del cerrojo al lanzar una excepción
  y una sola instancia de las colas al cargar el módulo. Con Gradle TestKit, comprobar
  que el plugin agrega `kore-sync` a Data. La fase 3 amplía esa instalación a los demás módulos.
  En CI, el consumidor de Maven Local de la fase 3 comprueba que los módulos generados
  comparten las colas de `koreSyncModule`.

### 3. Repositorios en cola

- **Entregable.** Envoltorio para `@Repository` con funciones en cola, `@Concurrent`,
  `@QueueKey`, `@SharedQueue`, validaciones y registro en Koin.
- **Archivos.** `kore-sync/`, `kore-annotations/`, `kore-compiler/`, `kore-gradle-plugin/`,
  `fixtures/` y `.github/scripts/check-sync-consumers.sh`.
- **Verificación.** El compilador cubre firmas, sobrecargas, herencia, claves, diagnósticos,
  registros y ejecución con Koin. TestKit comprueba la instalación de `kore-sync` por capa,
  en módulos sin capa y en apps de un solo módulo. El consumidor publicado carga dos módulos
  generados con `allowOverride(false)` y comprueba que las instancias comparten colas,
  incluso entre repositorios, y que las llamadas directas y las de claves distintas pueden solaparse.

### 4. Base de red (Hecha)

- **Entregable.** `NetworkError`, `safeApiCall` por plataforma, `NetworkErrorMapper`,
  `@HttpClientInstance` y `fakeHttpClient`. Ktorfit sigue disponible durante la migración.
- **Archivos.** `kore-networking/`, `kore-test/`, `kore-compiler/`, `kore-gradle-plugin/`,
  configuración de publicación y `.github/scripts/check-networking-consumers.sh`.
- **Verificación.** MockEngine cubre 2xx, 4xx/5xx con las dos formas de validación, cuerpo
  ilegible, timeout, IO, JSON inválido, cancelación y traducción de errores. Desktop y
  Android Host tienen pruebas con OkHttp contra un puerto cerrado y un servidor local que
  acepta la conexión sin responder. JS y Wasm tienen una prueba con el motor del navegador
  contra `127.0.0.1:65534`, que debe quedar sin un servicio a la escucha. Queda por ejecutar
  estas suites fuera del sandbox y confirmar el acceso a loopback en ChromeHeadless. En iOS,
  CI debe ejecutar en el simulador las pruebas comunes y las de clasificación de errores
  Darwin. La prueba con el motor Darwin real queda para el simulador en CI. El compilador
  cubre firmas, alias, cierre de clientes y duplicados por pistas y manifiestos. TestKit
  comprueba la instalación en KMP. CI comprueba los artefactos de Maven local y ejecuta el
  consumidor con los clientes por defecto y con nombre de una feature.

### 5. `@RemoteDS` en interfaces (Hecha)

- **Entregable.** Anotaciones HTTP, generación de `RemoteDSImpl`, resolución de
  `@DtoMapper` y validaciones.
- **Archivos.** `kore-annotations/`, `kore-networking/`, `kore-compiler/`, `fixtures/`
  y `.github/scripts/`.
- **Verificación.** `./gradlew :kore-compiler:test`,
  `./gradlew build publishToMavenLocal -Pkore.ios=false`,
  `bash .github/scripts/check-networking-consumers.sh` y
  `bash .github/scripts/check-networking-consumers.sh --kmp`.
  Pasaron en local; el consumidor KMP corre las pruebas en Android host, Desktop, JS y Wasm,
  con el plugin de Compose en el módulo de la app porque `app()` agrega `kore-compose`. En
  macOS, CI corre `./gradlew build publishToMavenLocal -Pkore.ios=true` y
  `bash .github/scripts/check-networking-consumers.sh --kmp-ios`.

### 6. Salida de Ktorfit (Hecha)

- **Entregable.** Plugin con `networking()` en lugar de `ktorfit()`, CLI con
  `kore new api`, fixtures y muestra Desktop migrados. Se retiran `kore-ktorfit`
  y sus pruebas específicas.
- **Archivos.** `kore-ktorfit/`, `settings.gradle.kts`, catálogo de versiones,
  `kore-gradle-plugin/`, `kore-compiler/`, `kore-annotations/`, `cli/`, `fixtures/`
  y `samples/desktop/`, incluido `FakeServer.kt`.
- **Verificación.** Desde la raíz del repositorio:

  ```bash
  (cd cli && go vet ./... && go test ./...)
  ./gradlew build publishToMavenLocal -Pkore.ios=false
  bash .github/scripts/check-networking-consumers.sh
  bash .github/scripts/check-networking-consumers.sh --kmp
  ./gradlew :samples:desktop:app:build :samples:desktop:feature:notes:test -Pkore.ios=false
  env -u ANTHROPIC_API_KEY ./gradlew :samples:desktop:app:run -Pkore.ios=false
  ```

  En la muestra, comprueba la carga, el alta, el rechazo de duplicados y el borrado en Notas.
  Desde «Acerca de», consulta Estado, reinicia y verifica que Notas recupera la lista inicial.

  Para compilar la fuente generada contra la publicación local:

  ```bash
  temporal=$(mktemp -d)
  (cd cli && go build -o "$temporal/kore" ./cmd/kore)
  "$temporal/kore" init Notas --dir "$temporal/notas" --package com.ejemplo.notas --maven-local --kore-version 0.0.0-local
  (
    cd "$temporal/notas"
    "$temporal/kore" new api notes Catalogo
    ./gradlew :features:notes:data:desktopTest :apps:main:compileKotlinDesktop -Pkore.ios=false
    ! rg -i 'ktorfit' --glob '*.kt' --glob '*.kts' --glob '*.toml'
  )
  ```

  En macOS, ejecuta también `./gradlew build publishToMavenLocal -Pkore.ios=true` y
  `bash .github/scripts/check-networking-consumers.sh --kmp-ios`.

  Pasaron en local el build, `go test`, los consumidores (JVM y KMP), los proyectos que genera la
  CLI con y sin Web (sin Ktorfit) y las pruebas de UI de la muestra contra `FakeServer`, que
  recorren Notas y el reinicio desde Estado.

### 7. Documentación y release (Hecha)

- **Entregable.** Guías de resultado, coordinación y red, y guía de migración en el CHANGELOG.
  El CHANGELOG indica que los repositorios pasan a correr en cola. La CLI pasa a
  0.9.0 y se actualiza `llms.txt` si aplica.
- **Archivos.** `site/`, `doc/`, `README.md`, `CHANGELOG.md`, `cli/` y la
  configuración de versión.
- **Verificación.** Desde la raíz del repositorio:

  ```bash
  ./gradlew build publishToMavenLocal -Pkore.ios=false
  bash .github/scripts/check-output-consumers.sh
  bash .github/scripts/check-sync-consumers.sh
  bash .github/scripts/check-networking-consumers.sh
  bash .github/scripts/check-networking-consumers.sh --kmp
  ./gradlew -p site/tutorial/12-red -Pkore.ios=false :app:test
  ./gradlew -p site/tutorial/13-multimodulo -Pkore.ios=false :app:test :tasks:test
  (cd site && npm ci && npm run diagnostics && npm run record && npm run verify && npm test)
  (cd cli && go test ./... && go run ./cmd/kore version)

  raiz=$(pwd)
  temporal=$(mktemp -d)
  (cd cli && go build -o "$temporal/kore" ./cmd/kore)
  "$temporal/kore" init Notas --dir "$temporal/notas" --package com.ejemplo.notas --web --kore-version 0.0.0-local --maven-local
  (cd "$temporal/notas" && bash "$raiz/.github/scripts/check-init-spec.sh" "$temporal/kore")
  ```

  Los tests de los pasos 12 y 13 compilan los ejemplos del tutorial de red y multimódulo.
  La CLI informa `0.9.0`. En macOS, ejecuta el build con `-Pkore.ios=true` y
  `bash .github/scripts/check-networking-consumers.sh --kmp-ios`.

## Riesgos

| Riesgo | Mitigación |
|---|---|
| Los repositorios existentes pasan a correr en cola por defecto desde la 0.9.0. | Explicar el cambio en la guía de migración en el CHANGELOG. |
| Una función que nunca termina, como un sondeo o una conexión abierta, bloquea las siguientes. Un ciclo entre repositorios que vuelve a la misma función también puede bloquear la cola. | Marcar con `@Concurrent` las operaciones que mantienen la cola ocupada o vuelven a entrar en ella. |
| Las llamadas que la implementación hace sobre `this` evitan el envoltorio. | Documentar el límite y probar las llamadas desde la interfaz y desde la implementación. |
| OkHttp, Darwin, CIO, JS y Wasm lanzan excepciones de red distintas. | Probar la clasificación de conectividad y timeouts en todos los motores. Comprobar también la cancelación. |
| La resolución de `@DtoMapper` depende de otros archivos del módulo. | Declarar las dependencias en KSP y verificar la regeneración incremental al cambiar los mappers. |
| Mantener anotaciones HTTP propias amplía la superficie que cubría Ktorfit. | Acotar las anotaciones y formatos a B4 y cubrir sus combinaciones con pruebas de generación y petición. |
| La retirada de Ktorfit rompe a quien lo usa en 0.8.x. | Explicar cómo migrar cliente, DTO, cuerpo, mapper y tratamiento de errores en la guía de migración en el CHANGELOG. |
