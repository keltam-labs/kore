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

- **Cada `@KtorfitInstance`** como `single<Ktorfit> { función(param = get(), …) }`, con `named("…")` si tiene
  nombre.
- **Cada `@Api`** como `single<Interfaz> { get<Ktorfit>().createInterfaz() }`, con el `named("…")` de su instancia si
  no es la por defecto.
- **`@Single` y `@Factory`** como `single { Clase(…) }` o `factory { Clase(…) }` para clases. Para funciones
  indica el tipo de retorno, como en `single<HttpClient> { httpClient(engine = get()) }`. Si hay nombre, añade el
  qualifier al registro, como en `factory<Formatter>(named("iso")) { isoFormatter() }`.
- **Cada fuente de datos** como `factory { NotesRemoteDS(api = get()) }`.
- **Cada `@Repository`** como `factory<NotesRepository> { NotesRepositoryImpl(remote = get()) }`.
- **Cada `@UseCase`** como `factory { AddNoteUC(repository = get(), lock = get()) }`.
- **Cada `@KoreModel`** como `viewModel { ViewModel(param = get(), …).also { it.bindKoreIntents { … } } }`: el
  despacho queda conectado al crearlo.

Las instancias de Ktorfit se ordenan por nombre, con la instancia por defecto primero. Los demás grupos se ordenan por
el nombre calificado de la interfaz, la clase o la función que genera el registro.

En una clase con `binds`, el último supertipo se agrega con `bind Tipo::class`. Los anteriores se agregan con
`.also { it bind Tipo::class }` para conservar la definición con su tipo original para el enlace siguiente:

```kotlin
single { SystemClock() }.also { it bind Clock::class } bind TimeSource::class
```

Los constructores y las funciones registradas reciben sus argumentos por nombre. Kore emite `get()` o
`getOrNull()` según si el parámetro admite null. Con `@Named("x")` de Kore, emite `get(named("x"))` o
`getOrNull(named("x"))`. Por compatibilidad, lee la primera anotación de nombre corto `Named`, toma su argumento
`value` o el primero disponible y usa el valor si es un texto que contiene algún carácter distinto de un espacio
en blanco. Los parámetros con valor por defecto se omiten. Las funciones se llaman por su nombre y deben carecer
de sobrecargas de primer nivel en su paquete, incluidas las visibles para KSP desde las dependencias.

El registro declara `@file:OptIn(KoreInternalApi::class)`. Con más de 50 definiciones, las divide en bloques de
hasta 50, cada uno en su propio `module { }`. El principal usa `includes(…)` para evitar el límite de tamaño
de un método de la JVM.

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
| Este módulo Gradle usa Kore pero no tiene punto de entrada: agrega una clase con @Kore (la app) o @KoreModule (una feature) | Agregar un punto de entrada al módulo que declara cualquier registro de Kore, incluidas las capas |
| Un módulo Gradle tiene un solo punto de entrada (@Kore o @KoreModule), pero hay N | Dejar uno solo |
| @Kore / @KoreModule va sobre una clase concreta, no genérica, con un constructor sin parámetros: se crea con `Clase()` | El punto de entrada es una marca: `class AppKore` |
| @KoreModule `<X>` debe ser pública: la app la lista en @Kore y usa su koinModule | Quitar `internal` o `private` |
| @Kore `<X>` debe ser pública o internal | Quitar `private` |
| @Kore lista `<X>` más de una vez | Dejar una |
| @Kore no puede listarse a sí misma en modules: ahí van los @KoreModule de las features | Quitarla de `modules` |
| @Kore lista `<X>`, pero no se encuentra su manifiesto (`<X>Manifest`): su módulo Gradle tiene que ser una dependencia de la app y correr el procesador de Kore | Agregar el módulo de la feature a las dependencias de la app y `kore-compiler` a su KSP |
| `<X>` usa kore-ktorfit: la app también tiene que depender de kore-ktorfit para validar sus instancias de Ktorfit | Agregar `kore-ktorfit` a la app |

Una definición de alias de `@Api` o de una anotación propia con `@DataSource` puede vivir en un módulo sin
punto de entrada. Usarla para registrar una interfaz de API o una clase de fuente activa el requisito.

### ViewModels

Kore reconoce `@KoinViewModel` por su nombre calificado, en `org.koin.android.annotation` o
`org.koin.core.annotation`. Si KSP no puede resolver la anotación, comprueba el nombre corto.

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
| @KtorfitInstance `<X>` debe devolver Ktorfit | Devolver un `Ktorfit` no nulo |
| @KtorfitInstance `<X>` tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre | Darle un nombre propio en el paquete |
| `<X>` lleva N anotaciones de @Api (@Api o un alias): una interfaz lleva una sola | Dejar una |
| @Api `<X>` debe ser una interfaz de Ktorfit | Ponerla sobre la interfaz |
| @Api `<X>` debe ser de primer nivel: Ktorfit la crea con `create<X>()` en su paquete | Sacarla de la clase que la contiene |
| @Api `<X>` debe ser pública o internal: la usa el módulo de Koin generado | Quitar `private` |
| La instancia de Ktorfit "`<n>`" se declara más de una vez: … | Cambiar el nombre de una; el mensaje lista dónde está cada una, también en las features |
| Hay N instancias de Ktorfit por defecto (@KtorfitInstance sin name), y solo puede haber una: … | Darle `name` a las demás |
| @Api `<X>` (de `<feature>`) pide la instancia de Ktorfit "`<n>`" (o la por defecto), pero ni la app ni sus features la declaran con @KtorfitInstance | Declararla en la app o en una feature que la app liste |

En una feature, solo se comprueban sus propias instancias (nombres repetidos, más de una por defecto): una API puede
pedir una instancia que declare la app u otra feature. La comprobación completa la hace la app.


### Casos de uso

| Mensaje | Qué hacer |
|---|---|
| @UseCase `<X>` debe llamarse <Base>UC | Darle una base y el sufijo `UC` |
| @UseCase `<X>` debe declarar una sola función pública operator fun invoke | Declarar un solo `invoke` público y operador |
| @UseCase `<X>` debe declarar como private el miembro `<miembro>` | Hacer privado el miembro o moverlo fuera del caso de uso |
| @UseCase `<X>` admite a lo sumo un parámetro de invoke de una clase del mismo paquete | Agrupar los datos propios en un parámetro |
| @UseCase `<X>`: la clase de parámetros `<tipo>` debe llamarse `<nombre esperado>` | Usar `<Base>Params` para la clase del mismo paquete |
| @UseCase `<X>`: la clase de resultado `<tipo>` debe llamarse `<nombre esperado>` | Usar `<Base>Result` también dentro de envoltorios como `Result` |

### Repositorios

| Mensaje | Qué hacer |
|---|---|
| @Repository `<X>` debe llamarse <Base>RepositoryImpl | Darle una base y el sufijo `RepositoryImpl` |
| @Repository `<X>` debe implementar directamente una única interfaz `<nombre esperado>` | Implementar directamente una interfaz con el nombre de la clase sin `Impl` |

### Fuentes de datos

| Mensaje | Qué hacer |
|---|---|
| La anotación @DataSource `<X>` debe terminar en DS | Darle a la anotación el sufijo `DS` |
| `<X>` lleva más de una anotación de fuente de datos: `<anotaciones>` | Dejar una |
| La fuente de datos `<X>` debe terminar en `<sufijo>` | Terminar el nombre de la clase con el nombre de la anotación |

### `@Single` y `@Factory`

En estas tablas, `<registro>` representa la anotación seguida por el nombre de la declaración
(por ejemplo, `@Single ejemplo.Cliente`).

| Mensaje | Qué hacer |
|---|---|
| `<registro>`: `<tipo>` en binds debe ser un supertipo de la clase | Dejar solo supertipos de la clase en `binds` |
| `<registro>` debe ser una función de primer nivel | Moverla al primer nivel del archivo |
| `<registro>` debe ser pública o internal: la llama el módulo de Koin generado | Quitar `private` |
| `<registro>` no puede ser de extensión ni genérica | Usar una función común sin parámetros de tipo |
| `<registro>` no puede ser suspend: Koin la llama desde un bloque sin suspensión | Quitar `suspend` y hacer el trabajo suspendido después de crear la dependencia |
| `<registro>` no admite binds en una función | Quitar `binds` y devolver el tipo que se quiere registrar |
| `<registro>` debe devolver un tipo resuelto, no nulo y distinto de Unit y Nothing | Corregir el tipo de retorno |
| `<registro>` tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre | Darle un nombre propio en el paquete |

### Clases que Kore crea por constructor

Estos mensajes valen para las clases con `@UseCase`, `@Repository`, una anotación de fuente de datos,
`@Single` o `@Factory`.

| Mensaje | Qué hacer |
|---|---|
| `<registro>` debe ser una clase concreta | Declarar una clase que se pueda instanciar |
| `<registro>` no puede ser genérica ni inner: Koin la crea con su constructor | Quitar los parámetros de tipo o mover la clase fuera de la instancia que la contiene |
| `<registro>` debe ser pública o internal: la crea el módulo de Koin generado | Hacer visibles la clase y las declaraciones que la contienen |
| `<registro>` necesita un constructor primario: con él lo crea Koin | Declarar un constructor primario |
| El constructor de `<registro>` debe ser público o internal: lo llama el módulo de Koin generado | Darle visibilidad pública o `internal` |

### Conflictos y duplicados

Kore compara la clase registrada, sin argumentos de tipo, y su qualifier dentro de cada módulo Gradle. Incluye
las interfaces de repositorio y de API, los ViewModels, las clases de casos de uso y de fuentes, las definiciones
sin capa con sus `binds` y retornos, y las instancias de Ktorfit. Los duplicados entre instancias de Ktorfit
tienen sus propios mensajes y también se comprueban entre módulos al compilar la app. Para los demás registros,
la comprobación de Kore se limita al módulo que los declara.

| Mensaje | Qué hacer |
|---|---|
| `<X>` lleva más de una anotación de registro de Kore: `<anotaciones>` | Dejar una anotación de registro |
| `<X>` tiene `<anotaciones>` de Kore y @Single de Koin Annotations: quedaría registrada dos veces en Koin | Quitar el @Single de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @Factory de Koin Annotations: quedaría registrada dos veces en Koin | Quitar el @Factory de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @KoinViewModel de Koin Annotations: quedaría registrada dos veces en Koin | Quitar @KoinViewModel. Con @KoreModel se usa el mensaje de la tabla de ViewModels |
| `<X>` y `<otras declaraciones>` registran `<tipo>` (`<qualifier>`) en Koin: quedaría solo una | Dejar un solo registro o distinguirlos con nombres donde la anotación lo permita |

`<qualifier>` vale `sin name` o `con name = "<nombre>"`. Las anotaciones `@Single` y `@Factory` de Koin
Annotations se identifican por su nombre calificado en `org.koin.core.annotation`.
