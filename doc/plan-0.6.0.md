# Plan de la 0.6.0. Pantallas y navegación

La 0.6.0 asocia las pantallas a rutas tipadas, permite navegar desde una acción y reúne los destinos
de la app en un registro generado. El Kore spec describe las pantallas y los flujos declarados.
El plan parte del [plan de la 0.5.0](plan-0.5.0.md) y del [esquema publicado](kore-spec.schema.json).

## Estado

| Fase | Estado |
|---|---|
| 1. Navigator en las acciones | Hecha |
| 2. Destinos y grafos | Hecha |
| 3. Hosts, Shell, guards y transiciones | Hecha |
| 4. CLI, documentación y release | Hecha |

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
`@KoreModel`. Kotlin 2.5.0 no avisa en el uso de `description = …`. KSP publica el aviso al compilar.
El parámetro se quita en la 0.7.0.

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
`(intent, Navigator)` o `(Navigator)`. El generador pasa el navegador limitado a esa acción. `InjectedParams` sigue
describiendo dependencias para Koin. La validación de destinos usa el contexto de cada llamada, también
cuando varias acciones comparten la cola.

Una orden que usa una ruta fuera de `navigatesTo` o un resultado cuyo tipo no figura en
`returnsResult` siempre falla. El error identifica el ViewModel, la acción y la ruta o el tipo de
resultado y sigue el mismo camino que cualquier excepción de una acción. `back()` prescinde de
declaración. Una acción sin `Navigator` puede declarar `navigatesTo` para documentar otros flujos. El runtime registra las
navegaciones efectivas como complemento de los flujos declarados para el futuro puente MCP.

### Registro, hosts y Shell (N4–N6)

KSP genera un registro por módulo y la app reúne los registros por el mismo mecanismo de descubrimiento
que el Kore spec. El nuevo artefacto `kore-navigation` usa Navigation Compose de JetBrains y ofrece
`koreDestinations(graph)` para instalar los destinos en el `NavHost` de la app. `KoreNavHost` usa el
mismo registro. La app puede seguir registrando composables sin `@KoreScreen` a mano.

### Todo con claves y anotaciones (N10)

Lo que se configura al escribir un `NavHost` a mano se declara en la clave del grafo o en la pantalla.
No hay un DSL de mapa. La pantalla gana sobre el grafo, y el grafo sobre el valor por defecto del host.

| Qué | En el grafo (`KoreGraph(…)`) | En la pantalla |
|---|---|---|
| Guards | `guards = listOf(RequiresSession)` | `@Guarded(…)` suma los suyos |
| Shell | `shell = SessionShell` | `@InShell(…)` la cambia, `@NoShell` la quita |
| Transición | `transition = SlideHorizontal` | `@WithTransition(…)` la cambia |
| Host | `host = PanelHost, compactHost = MainHost` | — |
| Tipo de destino | — | `@KoreScreen(kind = Dialog)` |

Cada grafo se declara en `navigation/routes` como un objeto que extiende la clase abstracta `KoreGraph`:

```kotlin
object Session : KoreGraph(
    guards = listOf(RequiresSession),
    shell = SessionShell,
    transition = SlideHorizontal,
)
object Assistant : KoreGraph(host = PanelHost, compactHost = MainHost)
object PanelHost : KoreHostKey
```

KSP no lee los argumentos del constructor, así que los valores del grafo se leen en ejecución, al
navegar y al armar el spec de la app.

**Transiciones.** Siguen el patrón de la Shell: una clave `KoreTransitionKey` en `navigation/routes`
y la implementación en un módulo `ui`, porque las animaciones son tipos de Compose. La implementación
es un objeto con `@KoreTransition(clave)` que implementa `NavTransition` (`enter`, `exit`, `popEnter`
y `popExit`, con valores por defecto) y sobrescribe solo lo que cambia. `kore-navigation` trae las
claves `Fade`, `SlideHorizontal`, `SlideVertical` y `None` con su implementación. Las transiciones
se aplican a destinos `Screen`. KSP rechaza `@WithTransition` en un diálogo o una hoja.

**Hosts.** Un host es una clave `KoreHostKey`; Kore trae `MainHost`, el host por defecto de todo
grafo. La app coloca cada host donde quiere: `KoreNavHost(start = LoginRoute)` es el principal y
`KoreNavHost(host = PanelHost, start = PanelInicio)` es el panel. Los hosts hermanos de una ventana
comparten un `KoreNavigationScope`. La raíz lee `LocalKoreCompact` y el router usa `compactHost` en
ese modo si el grafo lo declara. Cada host instala los destinos que pueden llegarle en ambos tamaños,
de modo que un cambio de tamaño conserva su pila. En compacto la app suele ocultar el panel.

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
    viewModel.NavigateWithKore()
    // El menú rodea el contenido del host.
    content()
}
```

Al reunir los módulos, KSP enlaza las claves anotadas con sus implementaciones y comprueba que no haya duplicados.
Las claves declaradas en el constructor del grafo se comprueban al construir el registro de la app.
La pantalla más alta de la pila decide qué Shell envuelve el `NavHost`. Los diálogos y hojas conservan
esa Shell. El host se mueve con `movableContentOf` y conserva su estado. Dos destinos seguidos con la misma clave comparten una
instancia de la Shell, de modo que el menú permanece en su sitio durante la transición. Un host
propio usa `KoreShellHost(navController) { NavHost(…) }`.

La Shell obtiene su ViewModel con `koinViewModel()` y el dueño por defecto de la composición.
`viewModel.NavigateWithKore()` consume sus órdenes a través de `LocalKoreNavigation`, disponible
también en el contenido del host. El router elige el host según el grafo de la ruta. Conecta cada
ViewModel una sola vez. Los destinos generados ya se conectan al crearse.

Al cambiar de entrada del menú con `navigate(R) { restoreStack() }`, el host guarda la pila anterior
y restaura la de la entrada nueva.
El destino inicial queda debajo de la entrada restaurada, por lo que Atrás puede volver al inicio.

### Resultados, guards y navegación entre features (N7–N9)

`nav.back(result = NotesIntent.NoteSaved(id))` entrega el intent al ViewModel de la entrada anterior
por su cola. El receptor se busca en el `ViewModelStore` de la entrada al entregar el resultado.
Si el ViewModel aún no existe, la entrada conserva el resultado hasta que el destino lo conecta.
El rechazo del despacho generado o el descarte por un redirect se reportan en `UncaughtIntentErrors`.

Un guard es una clase con `@KoreGuard(clave)` que implementa `Guard`
(`suspend fun check(route: Any): GuardResult`, con `Allow` o `Redirect(route)`), y Koin la construye con
sus dependencias. La clave (`object RequiresSession : KoreGuardKey`) vive en `navigation/routes`, porque
la implementación suele depender de otra feature. Una pantalla pide guards con `@Guarded(clave)`, que se
suman a los de su grafo. Se comprueban al entrar y al volver a activar la entrada, también con
`koreDestinations` en un host propio. Las pantallas ya autorizadas se mantienen visibles bajo un
diálogo y durante la vista previa del atrás predictivo. Los guards de grafo preceden a los de
pantalla y una clave compartida se ejecuta una vez. KSP comprueba las claves de `@Guarded` al
reunir la app y rechaza repeticiones en una pantalla. Las claves del grafo se validan al construir
el registro. El spec publica los guards efectivos.

Un redirect comprueba los guards de la ruta final y limpia la pila del host de su grafo. Las órdenes
se aplican en el hilo de la composición. Un guard puede suspender y navegar o revalidar por
`KoreNavigation`. Si cambia el host, la orden original se cancela en silencio. Un error de guard
al arrancar se reporta y permite montar el inicio original. En una orden posterior, el error
cancela la orden. Las transiciones se pueden definir por host, grafo o ruta.

La 0.6.0 incluye Atrás y Adelante del navegador en Web, enlazados al `MainHost` más externo. Los deep links quedan para después.

Las features comparten rutas mediante `navigation/routes`. Si una feature debe pedir una operación
sin conocer su ruta concreta, la app implementa una interfaz que expone en `core`. La guía documenta
este patrón con las dependencias existentes.

## Diseño del spec y de las herramientas

El esquema pasa a `schemaVersion: 2` y conserva el inventario por módulos. El spec suma `graphs` con
el host de cada grafo, `shells` y `screens`. Cada módulo publica sus implementaciones de Shell
como pares de clave y función. El inventario `guards` de cada módulo indica la clave y la clase
que la implementa. La app reúne esos inventarios con los fragmentos de cada módulo.
Cada pantalla publica ruta, grafo, descripción, argumentos con JSON Schema 2020-12 y ViewModel.
La Shell y la transición de pantalla se publican cuando cambian el valor del grafo. `shell: null`
representa `@NoShell` en un grafo con Shell. Los valores de cada grafo se completan en ejecución.
Cada acción suma
`navigatesTo` y `returnsResult`. KSP no lee el cuerpo de la acción, así que el resultado se declara
como las rutas: `@Action(Save::class, returnsResult = [NotesIntent.NoteSaved::class])`.
`back(result = …)` con un tipo no declarado falla siempre. Cada ruta se identifica por su nombre
calificado y su nombre serial, y la acción publica `navigates: true` si recibe un `Navigator`.
Los grafos y las pantallas llegan en la fase 2, dentro de esta misma versión del esquema. El spec de
la app lee las claves de guards y Shell declaradas por cada grafo. Las implementaciones de Shell y
guards y las asignaciones a hosts llegan en la fase 3.

`navigate(type, json)` decodifica rutas del registro usando el nombre serial, igual que
`dispatch(type, json)` identifica intents. Comparte el router con la navegación tipada.
Devuelve `Navigated` con la ruta final, `UnknownRoute` para un tipo desconocido, o
`InvalidArguments` para errores de decodificación y validación. `Failed` contiene un error
operativo del host, guard o controlador, incluidos los ciclos de redirects. `Cancelled`
indica que un cambio en el host invalidó la orden durante un check. La cancelación de la
corrutina se propaga. La API de texto prepara el puente MCP de la 0.7.0.
La app puede invocarla sobre la misma instancia de `KoreNavigation` que entrega a su ámbito.

| Comando | Qué genera |
|---|---|
| `kore init` | Grafos `Public` y `Session`, clave `SessionShell` y su Shell mínima. |
| `kore init --no-shell` | Un solo grafo, sin Shell. |
| `kore new screen` | Pantalla con `@KoreScreen` y su descripción. Con `--shell <clave>` agrega `@InShell`. |
| `kore new graph` | Un grafo en `navigation/routes`. |
| `kore new shell` | La clave en `navigation/routes` y su implementación en la app. |

El registro generado sustituye la inserción de `composable<…>` por marcador en las plantillas.
El sitio incorpora una guía de navegación y la referencia de sus anotaciones. El paso del tutorial que alterna
pantallas con un `if` usa rutas.

## Fases

La fase 3 se entrega en dos PRs. La 3a cubre hosts, Shell, transiciones y pilas por entrada de menú.
La 3b incorpora guards, resultados como intents, navegación por texto en el host e historial web.

### 1. Navigator en las acciones — Hecha

- **Entregable.** `Navigator` en `kore`, despacho con `navigatesTo`, spec v2 con los flujos de las
  acciones, consumo con `OnNavigation { }` y navegador de prueba en `kore-test` con
  `assertNavigated`, `assertBack(result)`, `assertBackTo<R>()`, `assertReplacedAll` y `assertNoNavigation`.
- **Tests.** Compilar las firmas existentes y la nueva, incluidas acciones que reciben varios tipos de
  intent. Comprobar los destinos permitidos, el diagnóstico ante rutas y resultados no declarados, el orden de las órdenes,
  `back()` sin declaración y el consumo sin un registro de destinos. Validar el spec exportado.
- **Hecho cuando.** Una acción navega desde una pantalla existente, su test verifica las órdenes
  sin Compose y el spec publica sus destinos declarados.

### 2. Destinos y grafos — Hecha

- **Entregable.** `@KoreScreen`, `KoreGraph`, deprecación de `KoreModel.description`, registros
  por módulo y app, `kore-navigation` con `koreDestinations` y `KoreNavHost`, y `route<R>()`.
  El registro proporciona `resolveRoute(type, json)`. La conexión de la navegación por texto al host
  llega en la fase 3. Con Navigation Compose 2.9.2, `BottomSheet` se presenta como un diálogo con el
  contenido anclado abajo.
- **Tests.** Compilar anotaciones con y sin grafo explícito y probar precedencia de descripciones.
  Verificar agregación con módulos directos e indirectos, destinos duplicados, resolución del ViewModel
  por entrada, cada modalidad de destino, argumentos con valores por defecto y rutas de texto válidas
  e inválidas. Comparar el inventario exportado con el registro.
- **Hecho cuando.** El mismo registro abre una ruta en ambos tipos de host, su ViewModel puede leer
  los argumentos y los destinos manuales conviven con los generados.

### 3. Hosts, Shell, guards y transiciones — Hecha

- **Entregable.** Hosts, Shell al nivel del host, pilas por entrada de menú, guards, transiciones,
  resultados como intents e historial web. El spec de la app incorpora el host, la Shell, los guards y la transición de cada grafo.
- **Tests.** En `desktopTest`, montar `KoreNavHost` y comprobar el enrutamiento entre hosts, el
  fallback compacto, el orden de guards y la limpieza de pila en un redirect. Comprobar que la Shell
  conserva su instancia entre pantallas del mismo grupo, que mover el host conserva su estado y que
  se restaura cada pila. Probar el orden de entrega de los resultados y los intents incompatibles.
  En Web, el host principal usa el enlace con el historial de Navigation Compose. Se revisó el
  contrato de la API de JetBrains y se añadió una prueba en `jsTest` con los eventos de historial.
  Ejecutar la prueba de historial y hacer la siguiente comprobación en Chrome
  para JS y Wasm con una app que monte `KoreNavHost`: abrir dos rutas, usar Atrás y Adelante del
  navegador, provocar un redirect, abrir otra ruta y repetir Atrás y Adelante. Comprobar que el
  destino al volver es el del redirect y que pegar un fragmento no abre otro destino. Cuando
  el navegador mueve directamente la pila, Kore comprueba la entrada activa antes de componer la
  pantalla protegida. La transición nativa puede retirar la pantalla anterior durante ese check.
- **Hecho cuando.** Una app puede compartir menú entre destinos, restaurar pilas y distribuir grafos
  entre hosts, y la navegación de vuelta funciona desde la app y desde el navegador.

### 4. CLI, documentación y release — Hecha

- **Entregable.** Plantillas y comandos de la CLI, guía, tutorial y referencia de la navegación. Notas de la 0.6.0 y
  preparación de los artefactos Gradle y los binarios de la CLI para su publicación desde el tag.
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
- **Deep links.** Resolver enlaces externos a rutas registradas.
