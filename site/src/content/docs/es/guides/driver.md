---
title: Driver
description: Consulta y controla una app de Kore desde su propio proceso.
---

Agrega `kore-driver` al módulo de la app y a cada feature donde KSP deba generar codificadores de estado.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-driver:0.3.0")
```

Al agregar la dependencia, `startKore()` carga el registro generado. Obtén `KoreDriver` de Koin.
El `KoreNavHost` más externo comparte la instancia de `KoreNavigation` con el driver. Si varios hosts
están al mismo nivel, puedes agruparlos en `KoreNavigationScope { … }`.

Si otra ventana crea un ámbito mientras la conexión compartida está ocupada, esa ventana usa su
propio router. Cuando se cierra la ventana que usa la conexión compartida, la primera que siga en
espera toma su lugar.

## Consultar y despachar

`screens()` devuelve una `List<KoreDriverScreen>` para todos los hosts activos, incluidos los que
no tienen nombre. Una entrada `Excluded` solo expone su clave `host` (`KoreHostKey`).
Una entrada `Visible` incluye el ID de instancia `screen`, la ruta `KoreObservedRoute` con su
`type` y sus `arguments`, la descripción, el estado y los intents disponibles. Cada
`KoreDriverIntent` indica su tipo, descripción e `inputSchema`. En `navigatesTo` solo aparecen los
destinos declarados por la acción que son visibles y para los que el driver permite la navegación
directa. Kore toma las descripciones de las pantallas y los destinos de la anotación `@Description`
de cada ruta.

`KoreDriverState.Encoded` contiene el valor JSON, que puede ser `null`. Si falta el ViewModel
o el codificador, el estado es `Unavailable`. Si falla la lectura o la codificación del estado,
`Unavailable.error` contiene la excepción. Ambas variantes incluyen `shape` si la especificación
describe el estado. Sin un ViewModel, la lista de intents queda vacía.

```kotlin
val driver = koin.get<KoreDriver>()
val main = driver.screens()
    .filterIsInstance<KoreDriverScreen.Visible>()
    .first { it.host == MainHost }
val result = driver.dispatch(
    type = "update-draft",
    json = """{"text":"Buy bread"}""",
    host = main.host,
    screen = main.screen,
)
```

`dispatch` y `back` reciben una `KoreHostKey` y usan `MainHost` por defecto. Si pasas `screen`,
el driver verifica la instancia al procesar el intent en la cola. Si cambió, vuelve a consultar
la pantalla. El resultado de `dispatch` distingue dos casos.

- `KoreDriverDispatchResult.Rejected` garantiza que la acción no se ejecutó ni se ejecutará. Puedes
  reintentar sin duplicarla. Entre las causas de rechazo están la falta de permisos y los errores de
  decodificación o validación que impiden ejecutar la acción.
- `KoreDriverDispatchResult.Handled` indica que la acción pudo ejecutarse o seguir en curso.
  No reintentes a ciegas. Revisa el error, el estado, los efectos y las órdenes de navegación
  capturados. Si se alcanza un destino excluido, el estado es `KoreDriverState.Excluded`.

| Resultado del despacho | Códigos de error | Reintento |
| --- | --- | --- |
| `Rejected` | `forbidden`, `unknown_intent`, `decoding`, `validation`, `stale`, `unavailable`, `timeout_not_started` | Es seguro reintentar tras corregir la causa. |
| `Handled` | `timeout_running`, `execution`, `stale`, `unavailable` | Comprueba la app antes de reintentar. La acción aún podría ejecutarse. |

La herramienta puede rechazar los argumentos (`invalid_arguments`) o el host (`unknown_host`) sin
llegar a despachar el intent. El JSON no distingue entre `Rejected` y `Handled`. Si cambia la instancia
de la pantalla (`stale`) o el despacho deja de estar disponible (`unavailable`), comprueba la app antes
de reintentar. Ambos resultados admiten esos códigos.

El driver solo devuelve `timeout_not_started` o `timeout_running` cuando se agota el plazo de `dispatch`.
Si la acción lanza una excepción de tiempo de espera o un error reservado para los rechazos, el driver
devuelve `execution` y conserva la causa original en Kotlin. Aunque falle la lectura o la codificación
del estado, el JSON conserva el error principal, los efectos y las órdenes de navegación visibles.

`KoreDriverError` incluye un `KoreDriverErrorCode`, el mensaje y la causa cuando existe.
`code.wire` identifica el error en el JSON de las herramientas.

Por defecto, `dispatch` espera hasta cinco segundos. Ese plazo incluye la espera en la cola de intents
y en el router.

- `timeout_not_started` significa que el plazo venció antes de iniciar el turno. Es seguro reintentar.
- `timeout_running` significa que la cola inició el turno, aunque quizá aún falte conectar el
  código de despacho o decodificar los argumentos.
  Evita reintentar. Si la acción falla después del plazo, el error llega a `UncaughtIntentErrors`.
- Una orden de navegación cuyo desenlace aún se desconoce aparece como `timed_out`. Conserva su turno
  en el router. En JSON solo lleva el campo `status`.

`navigate` y `back` respetan los guards. En Kotlin, consulta `outcome` para conocer el resultado cuando
el destino sea visible. `spec()` devuelve el contrato filtrado de la app.

`history()` devuelve un `Flow<List<KoreNavigationEvent>>` con los eventos visibles de las últimas
50 navegaciones completadas en ese ámbito. El driver comprueba la política cuando empiezas a observar
el flujo y cada vez que el router emite un valor. Solo recibes una actualización si cambia la lista
visible. Para una consulta puntual, usa `driver.history().first()`.

## Cómo llegar a una pantalla

Usa `driver.route(to = "note")` o llama a `kore_route` con `{"to":"note"}`. Pasa el nombre serial de la ruta.
El host por defecto es `MainHost`. Una ruta desconocida u oculta devuelve `unknown_route`.
Un nombre de host desconocido o ambiguo devuelve `unknown_host`.

- Si `direct` es `true`, usa `to` como `type` de `kore_navigate` y prepara `json` según el `inputSchema`
  del destino. La navegación valida los argumentos y ejecuta los guards.
- `path` indica la secuencia más corta de intents desde la pantalla activa, aunque también puedas
  navegar directamente. Vale `[]` si ya estás en el destino. En los demás casos, vale `null` si no hay
  una pantalla activa visible con un ViewModel disponible o si el driver no encuentra una secuencia
  de intents para llegar al destino.
  En caso de empate, Kore sigue el orden de los intents en la especificación y luego el de `navigatesTo`.
- Cada paso indica en qué host debes despachar el intent. Por ejemplo, en
  `{"host":"app.Panel","screen":"home","intent":"open","to":"note"}`, `screen` es el nombre serial de la ruta.
  Busca ese host en `kore_screen` para obtener el ID de instancia y los argumentos del intent. Pasa el host
  y el ID a `kore_dispatch`. Comprueba la pantalla activa antes de continuar. El próximo paso puede usar otro host.
- La búsqueda se detiene en las pantallas intermedias cuyo host depende del tamaño de la ventana. Si el host
  de algún paso no tiene nombre, `kore_route` devuelve `path: null`. En Kotlin, cada paso expone la clave del host.

`spec()` y `kore_spec` requieren el permiso `Spec`. Conservan la versión y el orden del documento.
Solo incluyen pantallas visibles, sus grafos y destinos visibles en `navigatesTo`. Omiten los ViewModels que solo usan pantallas ocultas. Si varias pantallas comparten un ViewModel, basta con que una pantalla visible permita despachar un intent para que aparezca en la lista.

Incluso sin permiso `Spec`, `kore_route` revela los intents y los destinos de las pantallas visibles
del recorrido. Cada paso requiere `Screen` para ambas pantallas y `Dispatch` para el intent en la
pantalla de origen. `Navigate` controla el acceso directo. Una acción puede llegar al destino sin ese permiso.

## Herramientas y límites

`tools()` publica los nombres, descripciones y esquemas disponibles. `call(name, arguments)` recibe un
`JsonElement` que contiene un objeto y devuelve un `JsonElement`. Omite `arguments` para enviar un objeto vacío.
Si tienes texto, usa `Json.parseToJsonElement(string = text)` antes de llamar a la herramienta.
Los fallos llevan `error.code` y `error.message`.

| Herramienta | Argumentos |
| --- | --- |
| `kore_screen` | `{}` |
| `kore_dispatch` | `type`, `json`, `screen` y `host` opcional |
| `kore_route` | `to` y `host` opcional |
| `kore_navigate` | `type` y `json` |
| `kore_back` | `host` opcional |
| `kore_history` | `{}` |
| `kore_spec` | `{}` |

En las herramientas, `json` es el objeto de argumentos. Copia la cadena `host` de `kore_screen`.
El driver busca primero `serialName` en la clave del host y luego el nombre calificado del host en el
grafo que genera KSP. Si no encuentra ninguno, usa el nombre calificado de la clase de la clave. Esta
última opción no está disponible en JS ni en Wasm. Usa un nombre único para cada host. `kore_screen`
y `kore_history` omiten las entradas de hosts sin nombre.

Para llamar a `kore_dispatch`, copia el ID de instancia `screen` y elige el `type` de la lista de intents
que devuelve `kore_screen` para ese host. El esquema de la herramienta se mantiene al cambiar de pantalla.
El host activo valida el intent.

Cada elemento de `Handled.effects` es un `KoreDriverEffect` con el efecto original y su `content`.
Para publicar los campos de los efectos, incluidos los valores predeterminados, anota con `@Serializable`
la raíz sellada de tu jerarquía de `UiEffect` y sus variantes concretas. Usa clases finales u objetos para las variantes.
El módulo generado debe poder acceder a todos esos tipos y ninguno puede tener parámetros de tipo.

En `kore_dispatch`, cada efecto tiene un `type` y solo `Encoded` incluye `content`. Un `data object`
se codifica como `{}`. Si falta el codificador (`NoEncoder`), falla la codificación (`Failed`) o el destino queda
excluido (`Excluded`), la herramienta solo publica el tipo. `Failed.error` conserva la excepción sin
alterar el error del despacho. Un rechazo devuelve `effects: []`. Si se agota el tiempo de espera, el
resultado solo incluye los efectos que el driver capturó hasta ese momento. El contenido tiene la misma
visibilidad que el estado. Mantén los efectos inmutables porque el driver los codifica al preparar el resultado.

En `kore_navigate`, `inputSchema.properties.type` contiene el `enum` de destinos navegables.
Su `description` lista los mismos destinos, uno por línea, en el formato `nombre serial: descripción`.
Si falta la descripción, la línea contiene solo el nombre serial.

`@Action(driver = false)` excluye una acción. `@KoreScreen(driver = false)` excluye una pantalla.
Registra un `KoreDriverPolicy` en Koin para evaluar permisos en cada consulta y ejecución. Sin ese
registro la política permite todas las operaciones que exponen las anotaciones.

El driver comprueba la política en cada lectura. Si un getter o un codificador de la app cambia la
política durante una llamada, el cambio se aplica en la siguiente. Las comprobaciones posteriores de
la llamada en curso también pueden detectarlo, pero el driver puede devolver datos que ya leyó y autorizó.
`dispatch` vuelve a comprobar el permiso justo antes de ejecutar la acción.

```kotlin
startKore {
    modules(
        modules = module {
            single<KoreDriverPolicy> { KoreDriverPolicy { it !is KoreOperation.Navigate } }
        },
    )
}
```

La política del ejemplo bloquea toda navegación directa desde el driver. Cuando excluyes una pantalla,
el driver oculta su ruta, sus argumentos, su estado y sus intents. También rechaza las solicitudes de
navegación directa a esa pantalla y de despacho de sus intents. La app aún puede llegar allí mediante
una acción permitida, una redirección de un guard o al volver atrás.

Si el host tiene nombre, `kore_screen` devuelve `{"host": …, "excluded": true}`. El despacho conserva
el resultado de cada orden, los tipos de efecto y el error de la acción, pero oculta la ruta y el estado
del destino excluido. Si el destino final está excluido, `kore_navigate` y `kore_back` devuelven
`excluded: true`. En Kotlin, `excluded` vale `true` y `outcome` vale `null` en ese caso. La especificación y el historial tienen
permisos independientes.
