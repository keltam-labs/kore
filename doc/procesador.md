# El procesador

`kore-compiler` es un procesador KSP2. Lee las anotaciones de Kore de un módulo Gradle, comprueba sus reglas y
genera el despacho de los intents, el registro en Koin y, en cada feature, su manifiesto. Esta página dice qué
genera, con qué nombres, y qué hace fallar la compilación. La configuración de Gradle está en
[«El procesador» del README](../README.md#el-procesador) y el uso de cada anotación, en la [guía](guia.md).

## Cómo corre

- **Una vez por módulo Gradle.** En un módulo multiplataforma corre sobre `commonMain` (`kspCommonMainMetadata`) y lo
  que genera lo ven todos los targets; en uno JVM, como los de [`samples/desktop`](../samples/desktop/README.md),
  sobre su única compilación (`ksp`).
- **En la primera ronda de KSP.** Lee lo que escribió el usuario, no lo que generan otros procesadores en esa misma
  tarea. El registro de una `@Api` llama a `create<Interfaz>()`, que genera Ktorfit en la misma tarea: el código
  generado lo nombra, y el compilador de Kotlin lo encuentra después.
- **No tiene opciones.** No lee argumentos de KSP (`ksp { arg(…) }`).
- **Si hay errores, no genera nada.** Los reporta todos juntos, cada uno sobre el símbolo que lo causa, y la tarea de
  KSP falla.

## Lo que genera

Cada archivo empieza con `// Generado por Kore (kore-compiler). No editar.` y va en el paquete de la clase que lo
origina. Con los nombres de la app de ejemplo:

| Archivo | Qué declara | Visibilidad |
|---|---|---|
| `NotesViewModelDispatch.kt`, uno por `@KoreModel` | `suspend fun dispatchNotesViewModelIntent(viewModel, intent)`: un `when` que llama a la `@Action` de cada intent | `internal`: la usa el registro y, en los tests, `bindKoreIntents` |
| `NotesKoreKoin.kt`, en una feature (`@KoreModule`) | `val NotesKore.koinModule: Module` | `public` |
| `AppKoreKoin.kt`, en la app (`@Kore`) | `val AppKore.koinModules: List<Module>`: el módulo de la app y el `koinModule` de cada feature de `@Kore(modules = …)`, en ese orden | La de la clase `@Kore`: `public` o `internal` |
| `NotesKoreManifest.kt`, solo en una feature | `class NotesKoreManifest`, con `@KoreManifest` y, si la feature usa `kore-ktorfit`, `@KtorfitManifest` | `public`: la lee la app al compilar |

El módulo de Koin tiene, en este orden:

- **Cada `@KtorfitInstance`** como `single<Ktorfit> { función(param = get(), …) }`, con `named("…")` si tiene nombre.
- **Cada `@Api`** como `single<Interfaz> { get<Ktorfit>().createInterfaz() }`, con el `named("…")` de su instancia si
  no es la por defecto.
- **Cada `@KoreModel`** como `viewModel { ViewModel(param = get(), …).also { it.bindKoreIntents { … } } }`: el
  despacho queda conectado al crearlo.

Los parámetros de un constructor `@KoreModel` y de una función `@KtorfitInstance` se piden igual: `get()`;
`get(named("x"))` si llevan `@Named("x")` (el de Koin Annotations, o cualquier `Named` con un `value`); `getOrNull()`
si su tipo admite null; y no se piden si tienen valor por defecto. Los argumentos van por nombre. El archivo del
registro declara `@file:OptIn(KoreInternalApi::class)`, así que el módulo no necesita ese opt-in salvo en sus tests.

Con muchas definiciones, el registro se parte en varios `module { }` que el principal incluye, para no pasar el
límite de tamaño de un método de la JVM. No cambia nada para quien lo usa.

### El manifiesto

La app no ve el código de sus features: solo sus clases compiladas. Por eso cada feature deja una clase con su
nombre más `Manifest`, que la app busca al compilar:

- **`@KoreManifest`** (sin argumentos) dice que la feature corrió el procesador de Kore. Si la app lista en `@Kore` un
  `@KoreModule` sin manifiesto, falla al compilar en vez de fallar al abrir una pantalla.
- **`@KtorfitManifest`** lista las instancias de Ktorfit que la feature declara (`provided`) y las que piden sus APIs
  (`requiredBy` y `required`, en pares; `""` es la instancia por defecto). La app junta los de todas sus features con
  los suyos y comprueba que cada API tenga su instancia y que ningún nombre se repita.

## Errores

Todos empiezan con `[Kore]` y apuntan al símbolo que los causa (la clase, la función o el parámetro); un problema que
viene de una feature apunta al `@Kore` de la app. `<X>` es el nombre del símbolo.

### Punto de entrada

| Mensaje | Qué hacer |
|---|---|
| Este módulo Gradle usa Kore pero no tiene punto de entrada: agrega una clase con @Kore (la app) o @KoreModule (una feature) | Un módulo con `@KoreModel`, `@Api` o `@KtorfitInstance` necesita su punto de entrada |
| Un módulo Gradle tiene un solo punto de entrada (@Kore o @KoreModule), pero hay N | Dejar uno solo |
| @Kore / @KoreModule va sobre una clase concreta, no genérica, con un constructor sin parámetros: se crea con `Clase()` | El punto de entrada es una marca: `class AppKore` |
| @KoreModule `<X>` debe ser pública: la app la lista en @Kore y usa su koinModule | Quitar `internal` o `private` |
| @Kore `<X>` debe ser pública o internal | Quitar `private` |
| @Kore lista `<X>` más de una vez | Dejar una |
| @Kore no puede listarse a sí misma en modules: ahí van los @KoreModule de las features | Quitarla de `modules` |
| @Kore lista `<X>`, pero no se encuentra su manifiesto (`<X>Manifest`): su módulo Gradle tiene que ser una dependencia de la app y correr el procesador de Kore | Agregar el módulo de la feature a las dependencias de la app y `kore-compiler` a su KSP |
| `<X>` usa kore-ktorfit: la app también tiene que depender de kore-ktorfit para validar sus instancias de Ktorfit | Agregar `kore-ktorfit` a la app |

### ViewModels

| Mensaje | Qué hacer |
|---|---|
| @KoreModel va sobre una clase | Ponerla sobre la clase del ViewModel |
| @KoreModel `<X>` debe ser una clase concreta | No puede ser `abstract`, `sealed`, una interfaz ni un `object` |
| @KoreModel `<X>` no puede ser genérica ni inner: Koin la crea con su constructor | Sacarle los parámetros de tipo, o moverla al primer nivel |
| @KoreModel `<X>` debe ser pública o internal: la crea el módulo de Koin generado | Quitar `private` |
| `<X>` tiene @KoreModel y @KoinViewModel: quedaría registrado dos veces en Koin. Quita @KoinViewModel | Dejar solo `@KoreModel` |
| @KoreModel `<X>` debe extender KoreViewModel | Extender `KoreViewModel<S, I, E>` |
| No se pudo leer el intent (el segundo tipo de KoreViewModel) de `<X>` | El tipo `I` no resuelve: suele ser un import que falta |
| El intent `<I>` de `<X>` debe ser sealed | Declararlo `sealed interface` (o `sealed class`) |
| @KoreModel `<X>` necesita un constructor primario: con él lo crea Koin | Declarar uno |
| El constructor de @KoreModel `<X>` debe ser público o internal: lo llama el módulo de Koin generado | Quitar `private` del constructor |

### Acciones

| Mensaje | Qué hacer |
|---|---|
| La @Action `<X>` no está en una clase con @KoreModel: nadie la llamaría | Moverla al ViewModel, o anotarlo con `@KoreModel` |
| La @Action `<X>` debe ser pública (ni internal ni private): la llama el código generado | Quitar el modificador |
| La @Action `<X>` no puede ser de extensión ni genérica | Hacerla una función miembro común |
| La @Action `<X>` no nombra ningún intent | `@Action(Intent::class)` |
| `<I>` en la @Action `<X>` no es un intent de `<Raíz>` | Nombrar intents del sealed del ViewModel |
| La @Action `<X>` recibe el intent o nada, pero tiene N parámetros | Dejar uno (el intent) o ninguno; lo demás va en el constructor |
| El parámetro de la @Action `<X>` debe ser `<T>` | El tipo del intent, o un supertipo común si atiende varios |
| El intent `<I>` tiene más de una @Action en `<X>` | Dejar una |
| Falta la @Action del intent `<I>` en `<X>` | Agregarla, o cubrirlo con la `@Action` de un sealed que lo contenga |
| La @Action de `<I>` nunca se llamaría: ya la atiende la @Action de un sealed que lo contiene | Quitar una de las dos |

### Ktorfit

| Mensaje | Qué hacer |
|---|---|
| @KtorfitInstance va sobre una función que devuelve Ktorfit | Ponerla sobre una función |
| @KtorfitInstance `<X>` debe ser una función de primer nivel | Sacarla de la clase u `object` |
| @KtorfitInstance `<X>` debe ser pública o internal: la llama el módulo de Koin generado | Quitar `private` |
| @KtorfitInstance `<X>` no puede ser de extensión ni genérica | Hacerla una función común |
| @KtorfitInstance `<X>` debe devolver Ktorfit | Declarar el tipo de retorno `Ktorfit` |
| `<X>` lleva N anotaciones de @Api (@Api o un alias): una interfaz lleva una sola | Dejar una |
| @Api `<X>` debe ser una interfaz de Ktorfit | Ponerla sobre la interfaz |
| @Api `<X>` debe ser de primer nivel: Ktorfit la crea con `create<X>()` en su paquete | Sacarla de la clase que la contiene |
| @Api `<X>` debe ser pública o internal: la usa el módulo de Koin generado | Quitar `private` |
| La instancia de Ktorfit "`<n>`" se declara más de una vez: … | Cambiar el nombre de una; el mensaje lista dónde está cada una, también en las features |
| Hay N instancias de Ktorfit por defecto (@KtorfitInstance sin name), y solo puede haber una: … | Darle `name` a las demás |
| @Api `<X>` (de `<feature>`) pide la instancia de Ktorfit "`<n>`" (o la por defecto), pero ni la app ni sus features la declaran con @KtorfitInstance | Declararla en la app o en una feature que la app liste |

En una feature, solo se comprueban sus propias instancias (nombres repetidos, más de una por defecto): una API puede
pedir una instancia que declare la app u otra feature. La comprobación completa la hace la app.
