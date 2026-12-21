---
title: Driver
description: Consulta y opera una app Kore desde su propio proceso.
---

Agrega `kore-driver` al módulo de la app y a cada feature donde KSP deba generar encoders de estado.

Configura el [acceso a GitHub Packages](/kore/es/reference/versions/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-driver:0.2.0")
```

La dependencia basta para activar la integración. `startKore()` carga el registro generado y el
`KoreNavHost` exterior se conecta al mismo `KoreNavigation` que usa el driver. También puedes agrupar
hosts hermanos en `KoreNavigationScope { … }`. Si otra ventana monta un ámbito mientras ese acceso
está ocupado, conserva un router propio. Al cerrar la ventana que usa el acceso compartido,
la primera que siga esperando lo toma. Obtén `KoreDriver` de Koin.

## Consultar y despachar

`screens()` devuelve una `List<KoreDriverScreen>` para todos los hosts activos, incluidos los que
no tienen nombre. Una entrada `Excluded` solo expone su clave `host` (`KoreHostKey`).
Una entrada `Visible` incluye el ID de instancia `screen`, la ruta `KoreObservedRoute` con su
`type` y sus `arguments`, la descripción, el estado y los intents disponibles. Cada
`KoreDriverIntent` indica su tipo, descripción, `inputSchema` y destinos permitidos en `navigatesTo`.
Las descripciones de pantalla y destino proceden de `@Description` en la ruta.

`KoreDriverState.Encoded` contiene el valor JSON, incluso si es `null`. Sin ViewModel o encoder,
el estado es `Unavailable`. Si falla la codificación, `Unavailable.error` contiene la excepción.
Ambas variantes incluyen `shape` cuando el spec describe el estado. Sin ViewModel, la lista de intents está vacía.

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

- `KoreDriverDispatchResult.Rejected` garantiza que la acción no se ejecutó ni se ejecutará. Es seguro
  reintentar sin duplicarla. Incluye permisos denegados y fallos de decodificación o validación
  que impidieron llamar al handler.
- `KoreDriverDispatchResult.Handled` indica que la acción pudo ejecutarse o seguir en curso.
  No reintentes a ciegas. Revisa el error, el estado, los efectos y las órdenes de navegación
  capturados. Si se alcanza un destino excluido, el estado es `KoreDriverState.Excluded`.

| Resultado del despacho | Códigos de error | Reintento |
| --- | --- | --- |
| `Rejected` | `forbidden`, `unknown_intent`, `decoding`, `validation`, `stale`, `unavailable`, `timeout_not_started` | Es seguro reintentar tras corregir la causa. |
| `Handled` | `timeout_running`, `execution`, `stale`, `unavailable` | Comprueba la app antes de reintentar. La acción aún podría ejecutarse. |

Antes del despacho, la herramienta también puede rechazar los argumentos o el host con
`invalid_arguments` o `unknown_host`. El JSON omite la rama. Si cambió la instancia de pantalla
(`stale`) o el despacho dejó de estar disponible (`unavailable`), comprueba la app antes de reintentar.
Solo el plazo del despacho externo puede
generar un código de timeout. Si el handler lanza un timeout o un error exclusivo de rechazo,
el driver devuelve `execution` y conserva la causa original en Kotlin. El JSON mantiene el error
primario y las capturas visibles aunque falle la lectura o la codificación del estado.

`KoreDriverError` incluye un `KoreDriverErrorCode`, el mensaje y la causa cuando existe.
`code.wire` identifica el error en el JSON de las herramientas.

El plazo incluye la espera en la cola de intents y en el router.

- `timeout_not_started` significa que el plazo venció antes de iniciar el turno. Es seguro reintentar.
- `timeout_running` significa que la cola inició el turno, incluso si aún esperaba el binding o la decodificación.
  Evita reintentar. Si la acción falla después del plazo, el error llega a `UncaughtIntentErrors`.
- Una orden de navegación cuyo desenlace aún se desconoce aparece como `timed_out`. Conserva su turno
  en el router. En JSON solo lleva el campo `status`.

`navigate` y `back` pasan por los guards. En Kotlin, su resultado contiene el desenlace en `outcome` cuando el destino
es visible. `spec()` devuelve el contrato filtrado de la app. `history()` devuelve un
`Flow<List<KoreNavigationEvent>>`. Comprueba la política al iniciar la recolección y en cada emisión
del router. Solo emite cuando cambia la lista visible. Usa `driver.history().first()` para una consulta puntual.

## Cómo llegar a una pantalla

Usa `driver.route(to = "note")` o llama a `kore_route` con `{"to":"note"}`. Pasa el nombre serial de la ruta.
El host por defecto es `MainHost`. Una ruta desconocida u oculta devuelve `unknown_route`.
Un nombre de host desconocido o ambiguo devuelve `unknown_host`.

- Si `direct` es `true`, usa `to` como `type` de `kore_navigate` y prepara `json` según el `inputSchema`
  del destino. La navegación valida los argumentos y ejecuta los guards.
- `path` es el camino más corto por intents desde la pantalla activa, incluso si hay acceso directo.
  Vale `[]` si ya estás en el destino. En otro caso, vale `null` si no hay una pantalla activa visible
  con un ViewModel disponible o si no hay camino.
  En caso de empate se usa el orden de los intents del spec y después el de `navigatesTo`.
- Cada paso indica en qué host debes despachar el intent. Por ejemplo, en
  `{"host":"app.Panel","screen":"home","intent":"open","to":"note"}`, `screen` es el nombre serial de la ruta.
  Busca ese host en `kore_screen` para obtener el ID de instancia y los argumentos del intent. Pasa el host
  y el ID a `kore_dispatch`. Comprueba la pantalla activa antes de continuar. El próximo paso puede usar otro host.
- La búsqueda se detiene en las pantallas intermedias cuyo host depende del tamaño de la ventana. Si el host
  de algún paso no tiene nombre, `kore_route` devuelve `path: null`. En Kotlin, cada paso expone la clave del host.

`spec()` y `kore_spec` requieren el permiso `Spec`. Conservan la versión y el orden del documento.
Solo incluyen pantallas visibles, sus grafos y destinos visibles en `navigatesTo`. Omiten los ViewModels
usados solo por pantallas ocultas. En un ViewModel compartido se incluye un intent si al menos una
pantalla visible permite despacharlo.

Aunque se deniegue `Spec`, `kore_route` revela los intents y destinos de las pantallas visibles del camino.
Cada paso requiere `Screen` para ambas pantallas y `Dispatch` para el intent en la pantalla de origen.
El permiso `Navigate` controla el acceso directo, sin impedir que una acción llegue al destino.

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
La clave usa su nombre calificado o el que genera KSP para su grafo.
También puedes declarar un `serialName` único en la clave.
`kore_screen` y `kore_history` omiten las entradas de hosts sin nombre.
Para `kore_dispatch`, toma el valor obligatorio de
`screen` y elige el `type` entre los intents que `kore_screen` devuelve para ese mismo host. El esquema de la
herramienta se mantiene al cambiar de pantalla y el host activo valida el intent.

Cada elemento de `Handled.effects` es un `KoreDriverEffect` con el efecto original y su `content`.
Anota la raíz de `UiEffect` y sus variantes con `@Serializable` para publicar sus campos, incluidos los valores
por defecto. En `kore_dispatch`, cada efecto tiene un `type` y solo `Encoded` incluye `content`. Un `data object`
se codifica como `{}`. Sin encoder (`NoEncoder`), si falla la codificación (`Failed`) o si el destino está
excluido (`Excluded`), solo se publica el tipo. El fallo queda en `Failed.error` y no cambia el error del despacho.
Un rechazo devuelve `effects: []`. El resultado de un timeout solo incluye las emisiones capturadas hasta ese momento.
El contenido sigue la misma visibilidad que el estado y se codifica al armar el resultado: mantén los efectos inmutables.

En `kore_navigate`, `inputSchema.properties.type` contiene el `enum` de destinos navegables.
Su `description` lista los mismos destinos, uno por línea, en el formato `nombre serial: descripción`.
Si falta la descripción, la línea contiene solo el nombre serial.

`@Action(driver = false)` excluye una acción. `@KoreScreen(driver = false)` excluye una pantalla.
Registra un `KoreDriverPolicy` en Koin para evaluar permisos en cada consulta y ejecución. Sin ese
registro la política permite todas las operaciones que exponen las anotaciones.

El driver comprueba la política en cada lectura. Si la política cambia durante una llamada,
por ejemplo porque un getter o un encoder de la app la modifica, el cambio rige desde la siguiente.
La llamada en curso puede devolver los datos que el driver ya leyó y comprobó. `dispatch` vuelve
a comprobar el permiso justo antes de ejecutar el handler.

```kotlin
startKore {
    modules(
        modules = module {
            single<KoreDriverPolicy> { KoreDriverPolicy { it !is KoreOperation.Navigate } }
        },
    )
}
```

El ejemplo limita la apertura directa de rutas. Las exclusiones limitan lo que el driver ve y pide.
Una pantalla excluida oculta su ruta, argumentos, estado e intents. El driver rechaza navegar
directamente a ella o despachar sus intents. Una acción permitida, un redirect de guard o Atrás pueden
llegar a esa pantalla por decisión de la app. `kore_screen` muestra ese host como
`{"host": …, "excluded": true}`. El despacho conserva el desenlace de cada orden y omite la ruta y
el estado excluidos, pero conserva los tipos de efecto y el error de la acción. `navigate` y `back` indican `excluded` cuando el destino final está excluido.
El acceso al spec y al historial tiene permisos propios.
