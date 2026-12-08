---
title: Driver
description: Consulta y opera una app Kore desde su propio proceso.
---

Agrega `kore-driver` al módulo de la app y a cada feature donde KSP deba generar encoders de estado.

```kotlin
implementation("com.gucodero.kore:kore-driver:0.7.0")
```

La dependencia basta para activar la integración. `startKore()` carga el registro generado y el
`KoreNavHost` exterior se conecta al mismo `KoreNavigation` que usa el driver. También puedes agrupar
hosts hermanos en `KoreNavigationScope { … }`. Si otra ventana monta un ámbito mientras ese acceso
está ocupado, conserva un router propio. Obtén `KoreDriver` de Koin.

## Consultar y despachar

Llama a `screens()` desde una corrutina. Cada entrada de `screens` contiene el host, la ruta con nombre
serial y argumentos, y los intents disponibles con su `inputSchema` y `navigatesTo`. Si KSP generó
un encoder para el `UiState` con `@Serializable`, la entrada contiene su valor en `state`.
En los demás casos, `stateAvailable` es `false` y `stateShape` describe el estado según el spec.

```kotlin
val driver = koin.get<KoreDriver>()
val screens = driver.screens()
val result = driver.dispatch("update-draft", """{"text":"Comprar pan"}""")
```

`dispatch` usa el host principal por defecto. Devuelve el estado posterior, los efectos Kotlin y el desenlace de
cada orden de navegación. Para elegir otro host, usa el identificador de `screens()` como `host`. El plazo incluye la espera en la cola de intents y en el router. Una orden cuyo desenlace
aún se desconoce al vencer el plazo se marca `timed_out`. Las órdenes ya encoladas conservan su turno.
`navigate(type, json)` y `back(host)` pasan por los guards. En Kotlin, su resultado contiene el desenlace en `outcome` cuando el destino
es visible. `history()` entrega un flujo con las navegaciones visibles y `spec()` devuelve el contrato
estático de la app.

## Herramientas y límites

`tools()` publica los nombres, descripciones y esquemas disponibles. `call` acepta un objeto JSON o su representación
en texto y devuelve JSON. Los fallos llevan `error.code` y `error.message`.

| Herramienta | Argumentos |
| --- | --- |
| `kore_screen` | `{}` |
| `kore_dispatch` | `type`, `json` y `host` opcional |
| `kore_navigate` | `type` y `json` |
| `kore_back` | `host` opcional |
| `kore_history` | `{}` |
| `kore_spec` | `{}` |

En las herramientas, `json` es el objeto de argumentos y `host` es el identificador calificado que
devuelve `screens()`. La clave usa su nombre calificado o el que genera KSP para su grafo.
También puedes declarar un `serialName` único en la clave. Para `kore_dispatch`, `type` es uno de los intents que
`kore_screen` devuelve para el host. El esquema de la herramienta se mantiene al cambiar de pantalla
y el host activo valida el intent. El resultado JSON del despacho identifica cada efecto por su tipo.

`@Action(driver = false)` excluye una acción. `@KoreScreen(driver = false)` excluye una pantalla.
Registra un `KoreDriverPolicy` en Koin para evaluar permisos en cada consulta y ejecución. Sin ese
registro la política permite todas las operaciones que exponen las anotaciones.

```kotlin
startKore {
    modules(module {
        single<KoreDriverPolicy> { KoreDriverPolicy { it !is KoreOperation.Navigate } }
    })
}
```

El ejemplo limita la apertura directa de rutas. Las exclusiones limitan lo que el driver ve y pide.
Una pantalla excluida oculta su ruta, argumentos, estado e intents. El driver rechaza navegar
directamente a ella o despachar sus intents. Una acción permitida, un redirect de guard o Atrás pueden
llegar a esa pantalla por decisión de la app. `screens()` muestra ese host como
`{"host": …, "excluded": true}`. El despacho conserva el desenlace de cada orden y omite la ruta y
el estado excluidos. `navigate` y `back` indican `excluded` cuando el destino final está excluido.
El acceso al spec y al historial tiene permisos propios.
