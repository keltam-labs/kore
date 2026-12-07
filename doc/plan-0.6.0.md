# Plan de la 0.6.0. Pantallas y navegación

La 0.6.0 asocia las pantallas a rutas tipadas, permite navegar desde una acción y reúne los destinos
de la app en un registro generado. El Kore spec describe las pantallas y los flujos declarados.
El plan parte del [plan de la 0.5.0](plan-0.5.0.md) y del [esquema publicado](kore-spec.schema.json).

## Estado

| Fase | Estado |
|---|---|
| 1. Navigator en las acciones | Pendiente |
| 2. Destinos y grafos | Pendiente |
| 3. El mapa | Pendiente |
| 4. CLI, documentación y release | Pendiente |

## Decisiones tomadas

### Pantallas y argumentos (N1, N1b)

`@KoreScreen(route = R::class, graph = G::class, description = "…", kind = Screen)` va en el composable.
`kind` admite `Screen`, `Dialog` y `BottomSheet`. Si se omite `graph`, la pantalla pertenece al grafo
`Main`. KSP deduce el ViewModel del tipo de un parámetro del composable. **Ajuste de plantilla.**
Hoy la pantalla generada obtiene el ViewModel dentro de `Stateful<VM> { }`. La plantilla expondrá un
parámetro tipado y usará el mismo ViewModel en el contenido. El destino generado lo resuelve en el
ámbito de su entrada y la preview proporciona su propio handler de estado.

El ViewModel lee los argumentos con el ayudante `route<R>()` sobre `SavedStateHandle`. El constructor
actual pasa el handle a `defaultUiState`. El ayudante necesita conservarlo para las lecturas posteriores
y un decodificador que pueda usar el soporte de rutas tipadas sin añadir Navigation Compose a `kore`.

La descripción del spec sale de `@KoreScreen` cuando la pantalla está anotada, incluso si el ViewModel
tiene una descripción. Durante la 0.6.0, los ViewModels sin pantalla anotada conservan la descripción
anterior como respaldo. **Ajuste de deprecación.** `KoreModel.description` es una propiedad del constructor
de una anotación. Marcar esa propiedad con `@Deprecated` en la 0.6.0 mantiene disponible
`@KoreModel`. Hay que verificar si Kotlin también avisa en el uso de `description = …` y documentar
la migración en cualquier caso. El parámetro se quita en la 0.7.0.

### Acciones y órdenes (N2, N3)

```kotlin
@Action(NotesIntent.Open::class, navigatesTo = [NoteRoute::class])
fun open(intent: NotesIntent.Open, nav: Navigator) {
    nav.navigate(NoteRoute(intent.id)) { singleTop() }
}
```

`Navigator` vive en `kore`, sin Compose. Ofrece
`navigate(route) { singleTop(); restoreStack(); popUpTo<R>() }`,
`back(result = …)`, `backTo<R>()` y `replaceAll(route)`. Encola las órdenes para el host.
El host conserva el controlador y consume las órdenes en orden. La pantalla puede consumirlas con
`OnNavigation { }` antes de adoptar el registro generado. Los callbacks basados en `UiEffect` siguen disponibles.

**Ajuste del despacho.** `ViewModelResolver` admite hoy cero parámetros o un intent compatible y
`DispatchGenerator` elige los argumentos con `takesIntent`. El resolutor acepta además la firma
`(intent, Navigator)` y el generador pasa el navegador limitado a esa acción. `InjectedParams` sigue
describiendo dependencias para Koin. La validación de destinos usa el contexto de cada llamada, también
cuando varias acciones comparten la cola.

En debug y en `kore-test`, una orden dirigida a una ruta fuera de `navigatesTo` falla con un mensaje
que identifica la acción y la ruta. `back()` prescinde de declaración. El runtime registra las
navegaciones efectivas como complemento de los flujos declarados para el futuro puente MCP.

### Registro, hosts y Shell (N4–N6)

KSP genera un registro por módulo y la app reúne los registros por el mismo mecanismo de descubrimiento
que el Kore spec. El nuevo artefacto `kore-navigation` usa Navigation Compose de JetBrains y ofrece
`koreDestinations(graph)` para instalar los destinos en el `NavHost` de la app. `KoreNavHost(navigation)`
usa el mismo registro. La app puede seguir registrando composables sin `@KoreScreen` a mano.

Cada grafo se declara como `object X : KoreGraph` en `navigation/routes`. El mapa asigna grafos
a hosts. **Ajuste de nombres.** En los ejemplos, `MainHost` y `PanelHost` nombran los hosts para
distinguirlos del grafo predeterminado `Main`. La notación del mapa es ilustrativa.

```kotlin
koreNavigation(start = HomeRoute) {
    host(MainHost) {
        graph(Public)
        graph(Session) {
            guard { /* permitir o redirigir */ }
            transitions(/* … */)
        }
    }
    host(PanelHost) {
        graph(Assistant, onCompact = MainHost)
    }
}
```

El navegador resuelve el host a partir del grafo de la ruta. En tamaño compacto, `Assistant` se muestra
en `MainHost`. El mapa comprueba que el destino inicial y los destinos registrados tengan un grafo
asignado a un host. La plantilla de un solo grafo puede usar `Main`.

La clave `object SessionShell : KoreShellKey` vive en `navigation/routes`. Así una feature puede
pedirla con `@InShell(SessionShell::class)` sin depender de `apps/main`. La app aporta la implementación.

La implementación es un composable con `@KoreShell`, igual que una pantalla lleva `@KoreScreen`; no
hace falta una clase ni una interfaz. KSP exige un parámetro `content: @Composable () -> Unit` y
admite otros con valor por defecto, como el ViewModel de la Shell.

```kotlin
@KoreShell(SessionShell::class)
@Composable
fun MainShell(
    content: @Composable () -> Unit,
    viewModel: ShellViewModel = koinViewModel(),
) {
    // El menú rodea el contenido del host.
    content()
}
```

Al reunir los módulos, KSP enlaza la clave con su implementación y falla si falta una implementación.
El destino activo decide si el `NavHost` se muestra dentro de una Shell y cuál usa. El host se mueve
con `movableContentOf` y conserva su estado. Dos destinos seguidos con la misma clave comparten una
instancia de la Shell, de modo que el menú permanece en su sitio durante la transición. Un host
propio usa `KoreShellHost { NavHost(…) }`. Al cambiar de entrada del menú con
`navigate(R) { restoreStack() }`, el host guarda la pila anterior y restaura la de la entrada nueva.

### Resultados, guards y navegación entre features (N7–N9)

`nav.back(result = NotesIntent.NoteSaved(id))` entrega el intent al ViewModel de la entrada anterior
por su cola. Se identifica la entrada de vuelta y se comprueba que su despacho acepta el intent.
Si no lo acepta, el error llega a `UncaughtIntentErrors`.

Los guards de un grafo se evalúan en el orden del mapa. Un redirect limpia la pila del host y abre
el destino indicado. Las transiciones se pueden definir por host, grafo o ruta. La 0.6.0 incluye el
historial del navegador en Web, con atrás y adelante. Los deep links quedan para después.

Las features comparten rutas mediante `navigation/routes`. Si una feature debe pedir una operación
sin conocer su ruta concreta, la app implementa una interfaz que expone en `core`. La guía documenta
este patrón con las dependencias existentes.

## Diseño del spec y de las herramientas

El esquema pasa a `schemaVersion: 2` y conserva el inventario por módulos. El spec suma `graphs` con
la asignación de host tomada del mapa de la app, `shells` y `screens`. Cada pantalla publica ruta,
grafo, Shell si corresponde, descripción, argumentos con JSON Schema 2020-12 y ViewModel. En el
spec de un módulo, el host queda pendiente de resolución hasta reunir el mapa. Cada acción suma
`navigatesTo` y `returnsResult`. KSP no lee el cuerpo de la acción, así que el resultado se declara
como las rutas: `@Action(Save::class, returnsResult = [NotesIntent.NoteSaved::class])`. En debug y en
`kore-test`, `back(result = …)` con un tipo no declarado falla con un mensaje claro.

`navigate(type, json)` decodifica rutas del registro usando el nombre serial, igual que
`dispatch(type, json)` identifica intents. Usa la misma cola de órdenes que la navegación tipada.
Como quien la llama no es un ViewModel, sino el puente, no lanza ni usa `UncaughtIntentErrors`: devuelve
un `KoreNavigationResult` (`Navigated`, `UnknownRoute` o `InvalidArguments`, con las violaciones en
JSON Pointer como `dispatch`). La API de texto prepara el puente MCP de la 0.7.0.

| Comando | Qué genera |
|---|---|
| `kore init` | Grafos `Public` y `Session`, clave `SessionShell`, Shell mínima y mapa. |
| `kore init --no-shell` | Un solo grafo y un mapa sin Shell. |
| `kore new screen` | Pantalla con `@KoreScreen` y su descripción. Con `--shell <clave>` agrega `@InShell`. |
| `kore new graph` | Un grafo en `navigation/routes`. |
| `kore new shell` | La clave en `navigation/routes` y su implementación en la app. |

El registro generado sustituye la inserción de `composable<…>` por marcador en las plantillas.
El sitio incorpora una guía de navegación y la referencia del mapa. El paso del tutorial que alterna
pantallas con un `if` usa rutas.

## Fases

Cada fase se entrega en un PR.

### 1. Navigator en las acciones

- **Entregable.** `Navigator` en `kore`, despacho con `navigatesTo`, spec v2 con los flujos de las
  acciones, consumo con `OnNavigation { }` y navegador de prueba en `kore-test` con
  `assertNavigated`, `assertBack(result)` y `assertNoNavigation`.
- **Tests.** Compilar las firmas existentes y la nueva, incluidas acciones que reciben varios tipos de
  intent. Comprobar los destinos permitidos, el diagnóstico en debug y tests, el orden de las órdenes,
  `back()` sin declaración y el consumo sin un registro de destinos. Validar el spec exportado.
- **Hecho cuando.** Una acción navega desde una pantalla existente, su test verifica las órdenes
  sin Compose y el spec publica sus destinos declarados.

### 2. Destinos y grafos

- **Entregable.** `@KoreScreen`, `KoreGraph`, deprecación de `KoreModel.description`, registros
  por módulo y app, `kore-navigation` con `koreDestinations` y `KoreNavHost`, y `route<R>()`.
  El registro proporciona el decodificador de `navigate(type, json)`.
- **Tests.** Compilar anotaciones con y sin grafo explícito y probar precedencia de descripciones.
  Verificar agregación con módulos directos e indirectos, destinos duplicados, resolución del ViewModel
  por entrada, cada modalidad de destino, argumentos con valores por defecto y rutas de texto válidas
  e inválidas. Comparar el inventario exportado con el registro.
- **Hecho cuando.** El mismo registro abre una ruta en ambos tipos de host, su ViewModel puede leer
  los argumentos y los destinos manuales conviven con los generados.

### 3. El mapa

- **Entregable.** Hosts, Shell al nivel del host, pilas por entrada de menú, guards, transiciones,
  resultados como intents e historial web. El spec de la app incorpora las asignaciones del mapa.
- **Tests.** En `desktopTest`, montar `KoreNavHost` y comprobar el enrutamiento entre hosts, el
  fallback compacto, el orden de guards y la limpieza de pila en un redirect. Comprobar que la Shell
  conserva su instancia entre pantallas del mismo grupo, que mover el host conserva su estado y que
  se restaura cada pila. Probar el orden de entrega de los resultados y los intents incompatibles.
  En Web, comprobar atrás y adelante en el navegador, también tras un redirect.
- **Hecho cuando.** Una app puede compartir menú entre destinos, restaurar pilas y distribuir grafos
  entre hosts, y la navegación de vuelta funciona desde la app y desde el navegador.

### 4. CLI, documentación y release

- **Entregable.** Plantillas y comandos de la CLI, guía, tutorial y referencia del mapa. Publicación
  de la 0.6.0 con los artefactos Gradle y los binarios de la CLI.
- **Tests.** Ejecutar `go test ./...` en `cli/` con casos golden para los nuevos comandos y flags.
  Compilar proyectos de `kore init` con Shell y sin ella, incluida la variante Web. Ejecutar los
  ejemplos del sitio sobre un proyecto recién generado y verificar los artefactos del release.
- **Hecho cuando.** El proyecto recién generado abre su primera pantalla a través del registro,
  la guía permite agregar un grafo y una Shell, y los artefactos de la 0.6.0 se pueden instalar.

## Después de la 0.6.0

- **Puente `kore-agent` (MCP).** En la 0.7.0, usar el spec y las navegaciones observadas para
  consultar la pantalla activa, despachar intents y navegar por texto. Se habilita por opt-in en
  builds de desarrollo y queda deshabilitado por defecto en release.
- **`kore docs`.** Generar documentación de pantallas, acciones y flujos.
- **Índice JSONL.** Exportar fragmentos por pantalla y acción para su indexación.
- **Deep links.** Resolver enlaces externos a rutas del mapa.
