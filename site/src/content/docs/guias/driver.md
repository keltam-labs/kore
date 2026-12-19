---
title: Driver
description: Consulta y opera una app Kore desde su propio proceso.
---

Agrega `kore-driver` al módulo de la app y a cada feature donde KSP deba generar encoders de estado.

Configura el [acceso a GitHub Packages](/kore/referencia/versiones/#resolver-desde-github-packages).

```kotlin
implementation("com.keltam.kore:kore-driver:0.2.0")
```

La dependencia basta para activar la integración. `startKore()` carga el registro generado y el
`KoreNavHost` exterior se conecta al mismo `KoreNavigation` que usa el driver. También puedes agrupar
hosts hermanos en `KoreNavigationScope { … }`. Si otra ventana monta un ámbito mientras ese acceso
está ocupado, conserva un router propio. Al cerrar la ventana que usa el acceso compartido,
la primera que siga esperando lo toma. Obtén `KoreDriver` de Koin.

## Consultar y despachar

Llama a `screens()` desde una corrutina. Cada pantalla visible incluye el `host`, el identificador de
instancia `screen`, la ruta con nombre serial y argumentos, y los intents disponibles con su
`inputSchema` y `navigatesTo`. `kore_screen` incluye `description` en la pantalla y en cada destino
de `navigatesTo` si la clase de la ruta tiene una `@Description` no vacía. La descripción del intent
procede de su propia clase. Si KSP generó
un encoder para el `UiState` con `@Serializable`, la entrada contiene su valor en `state`.
En los demás casos, `stateAvailable` es `false` y `stateShape` describe el estado según el spec.

```kotlin
val driver = koin.get<KoreDriver>()
val main = driver
    .screens()
    .getValue(key = "screens")
    .jsonArray
    .map { it.jsonObject }
    .first { it["host"]?.jsonPrimitive?.content == MainHost.serialName }
val result = driver.dispatch(
    type = "update-draft",
    json = """{"text":"Comprar pan"}""",
    screen = main.getValue(key = "screen").jsonPrimitive.content,
)
```

`dispatch` usa el host principal por defecto. Devuelve el estado posterior, los efectos Kotlin y el desenlace de
cada orden de navegación. Para elegir otro host, usa el identificador de `screens()` como `host`. En Kotlin,
`screen` es opcional. Cuando lo pasas, el driver verifica la instancia al atender el intent en la cola.
Si la instancia cambió, devuelve `stale`. Vuelve a consultar la pantalla antes de despachar.

El plazo incluye la espera en la cola de intents y en el router.

- `timeout_not_started` significa que el intent se retiró de la cola. Es seguro reintentar.
- `timeout_running` significa que el intent ya había empezado. Evita reintentar. Si la acción falla después
  del plazo, el error llega a `UncaughtIntentErrors`.
- Una orden de navegación cuyo desenlace aún se desconoce aparece como `timed_out`. Conserva su turno
  en el router. En JSON solo lleva el campo `status`.

`navigate` y `back` pasan por los guards. En Kotlin, su resultado contiene el desenlace en `outcome` cuando el destino
es visible. `history()` entrega un flujo con las navegaciones visibles y `spec()` devuelve el contrato
estático de la app.

## Herramientas y límites

`tools()` publica los nombres, descripciones y esquemas disponibles. `call` acepta un objeto JSON o su representación
en texto y devuelve JSON. Los fallos llevan `error.code` y `error.message`.

| Herramienta | Argumentos |
| --- | --- |
| `kore_screen` | `{}` |
| `kore_dispatch` | `type`, `json`, `screen` y `host` opcional |
| `kore_navigate` | `type` y `json` |
| `kore_back` | `host` opcional |
| `kore_history` | `{}` |
| `kore_spec` | `{}` |

En las herramientas, `json` es el objeto de argumentos y `host` es el identificador calificado que
devuelve `screens()`. La clave usa su nombre calificado o el que genera KSP para su grafo.
También puedes declarar un `serialName` único en la clave. `screens()` omite los hosts sin nombre. Para `kore_dispatch`, toma el valor obligatorio de
`screen` y elige el `type` entre los intents que `kore_screen` devuelve para ese mismo host. El esquema de la
herramienta se mantiene al cambiar de pantalla y el host activo valida el intent. El resultado JSON del despacho identifica cada efecto por su tipo.

En `kore_navigate`, `inputSchema.properties.type` contiene el `enum` de destinos navegables.
Su `description` lista los mismos destinos, uno por línea, en el formato `nombre serial: descripción`.
Si falta la descripción, la línea contiene solo el nombre serial.

`@Action(driver = false)` excluye una acción. `@KoreScreen(driver = false)` excluye una pantalla.
Registra un `KoreDriverPolicy` en Koin para evaluar permisos en cada consulta y ejecución. Sin ese
registro la política permite todas las operaciones que exponen las anotaciones.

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
llegar a esa pantalla por decisión de la app. `screens()` muestra ese host como
`{"host": …, "excluded": true}`. El despacho conserva el desenlace de cada orden y omite la ruta y
el estado excluidos, pero conserva los efectos y el error de la acción. `navigate` y `back` indican `excluded` cuando el destino final está excluido.
El acceso al spec y al historial tiene permisos propios.
