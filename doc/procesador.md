# El procesador

`kore-compiler` es un procesador KSP2. Lee las anotaciones de Kore de un módulo Gradle, comprueba sus reglas y
genera el despacho de los intents, el registro en Koin y las pistas de cada módulo. Esta página dice qué
genera, con qué nombres, y qué hace fallar la compilación. La configuración de Gradle está en
[«Usarlo» del README](../README.md#usarlo) y el uso de cada anotación, en la [guía](guia.md).

## Cómo corre

- **Fuentes principales.** En un módulo multiplataforma corre sobre `commonMain` (`kspCommonMainMetadata`) y lo
  que genera lo ven todos los targets; en uno JVM, como los de [`samples/desktop`](../samples/desktop/README.md),
  sobre las fuentes principales (`ksp`). En apps Android con Kotlin integrado, KSP corre por variante de AGP
  y genera las fuentes en `build/generated/ksp/<variante>/kotlin`.
- **En la primera ronda de KSP.** Lee lo que escribió el usuario, no lo que generan otros procesadores en esa misma
  tarea. El registro de una `@Api` llama a `create<Interfaz>()`, que genera Ktorfit en la misma tarea: el código
  generado lo nombra, y el compilador de Kotlin lo encuentra después.
- **Si hay errores, no genera nada.** Los reporta todos juntos, cada uno sobre el símbolo que lo causa, y la tarea de
  KSP falla.

## Opciones de KSP

El plugin `com.gucodero.kore` pasa estas opciones. Si configuras KSP a mano, usa `ksp { arg("clave", "valor") }`.

| Opción | Qué hace | Valor con el plugin |
|---|---|---|
| `kore.moduleId` | Id único del módulo. Si se omite, usa el nombre calificado de la entrada anotada o, en una app sin `@Kore`, el valor de `kore.package`. | Ruta del proyecto Gradle, como `:feature:notes`. |
| `kore.app` | Acepta `true` o `false`. Con `true` activa la generación y validación de app. Si se omite, `@Kore` identifica la app. | Pasa `true` con `app()`, `application` o `com.android.application`. En los demás casos se omite. |
| `kore.start` | Acepta `true` o `false`. Por defecto, KSP incluye las dos sobrecargas de `startKore` en `KoreModules.kt` para la app sin `@Kore`. Con `false` omite esas funciones. | `false` en apps, donde las escribe el plugin. En features se omite. |
| `kore.package` | Paquete para `KoreStart.kt` del plugin y para `koreModules` en apps sin `@Kore`. KSP requiere el paquete en esas apps. Las pistas siempre van en `com.gucodero.kore.generated`. | `packageName`, `namespace` de Android o `group` de Gradle, en ese orden. |
| `kore.exclude` | Lista de ids separados por comas. Se aplica al descubrimiento de una feature o app. Una lista explícita en `@Kore(modules = …)` carga sus entradas en el orden declarado. | Los ids de `exclude(…)`. |

## Lo que genera

Cada archivo empieza con `// Generado por Kore (kore-compiler). No editar.`

| Archivo | Qué declara | Paquete y visibilidad |
|---|---|---|
| `NotesViewModelDispatch.kt`, uno por `@KoreModel` | `suspend fun dispatchNotesViewModelIntent(viewModel, intent)`: un `when` que llama a la `@Action` de cada intent | En el paquete del ViewModel, `internal`. Lo usan el registro y `bindKoreIntents` en los tests. |
| `KoreModule_<id>.kt`, uno por módulo, incluida la app | Un `object KoreModule_<id>` con `@KoreModuleHint` y `val module: Module` | Público, en `com.gucodero.kore.generated`. |
| `KoreModules.kt`, en la app sin `@Kore` | `val koreModules: List<Module>`: primero el módulo de la app y luego los descubiertos, ordenados por id. Con KSP configurado a mano y `kore.start` omitido o en `true`, también declara las dos sobrecargas de `startKore`. | Público, en `kore.package`. |
| `AppKoreKoin.kt`, en la app con `@Kore` | `val AppKore.koinModules: List<Module>`: el módulo de la app seguido de las entradas explícitas o, si la lista está vacía, de los módulos descubiertos | En el paquete y con la visibilidad de la clase `@Kore`. |
| `NotesKoreKoin.kt`, en una feature con `@KoreModule` | `val NotesKore.koinModule: Module`, que devuelve la misma instancia que el `object` de la pista | Público, en el paquete de la entrada. |
| `NotesKoreManifest.kt`, en una feature con `@KoreModule` | `class NotesKoreManifest` con `@KoreManifest` y, si declara APIs o instancias, `@KtorfitManifest` | Público, en el paquete de la entrada. |

El plugin genera `KoreStart.kt` por separado. Desde Java y desde un framework Kotlin/Native importado en
Swift mediante Objective-C, el arranque está en `KoreStartKt.startKore()`. Configurando KSP a mano con
`kore.start` omitido, las funciones siguen en `KoreModulesKt`. Una app con `@Kore` y arranque del
plugin conserva la extensión de la entrada anotada y obtiene un `koreModules` interno en `kore.package`.

`startKore { … }` aplica la configuración de Koin (logger, `allowOverride`, `androidContext` y propiedades)
antes de cargar `koreModules`. Los módulos adicionales del bloque también se cargan primero. Si un módulo
adicional y Kore registran la misma clave, gana la definición de Kore con la política predeterminada y el
arranque falla con `allowOverride(false)`. Para reemplazar una definición de Kore, llama a
`loadKoinModules(…)` después de `startKore()` o arranca manualmente con `startKoin` y carga el reemplazo al final.

La sobrecarga sin argumentos se emite por separado para poder llamarla desde Swift, que no recibe los valores por defecto
de Kotlin. Las apps con `@Kore`, incluida la lista explícita obsoleta, conservan la extensión
`AppKore.koinModules` como API de arranque.

El nombre de la pista conserva los alfanuméricos ASCII del id, escribe `_` como `__`, `:` como `_c` y cada
otra unidad UTF-16 como `_x` seguido de cuatro dígitos hexadecimales. Por ejemplo, `:feature:notes` genera
`KoreModule__cfeature_cnotes`. Si el módulo carece de declaraciones de Kore, entrada anotada, id y marca de app,
el procesador termina sin generar archivos.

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

### Las pistas y la validación de Ktorfit

KSP lee los `object` compilados con `@KoreModuleHint` en el paquete fijo de las dependencias visibles en el
classpath de compilación. El módulo generado usa `includes(…)` con sus módulos de Koin, ordenados por id. El
`object` conserva la misma instancia de `Module` aunque Koin llegue a ella por dos rutas.

- `id` identifica el módulo e `includes` enumera los ids incluidos directa e indirectamente.
- `provided` enumera las instancias de Ktorfit declaradas; `providedBy` conserva sus ids de origen.
- `requiredBy` y `required` enumeran las APIs que necesitan una instancia que su módulo no declara y el nombre de
  esa instancia. `requiredFrom` conserva el id del módulo que declara cada API. `""` indica la instancia por defecto.
- `featureEntry` guarda el nombre calificado de la clase `@KoreModule` si existe.

La app valida sus registros de Ktorfit junto con los de todo lo que carga, incluidas las dependencias indirectas.
Cada API debe encontrar su instancia y solo puede haber una por nombre y una por defecto. Los registros de Ktorfit
que llegan en varias pistas se reúnen por sus datos y su origen. Los módulos excluidos quedan fuera de esa
validación. Las pistas excluidas siguen en el classpath y se comprueban al buscar conflictos de ids y clases.

Con `@Kore(modules = …)`, la app valida las pistas de esas entradas y sus inclusiones. Para una feature compilada
sin pista con una versión anterior, busca su clase `<Entrada>Manifest` con `@KoreManifest` y lee, si existe, el
`@KtorfitManifest` con `provided`, `requiredBy` y `required`. En este modo la pista de la app describe solo su
módulo de Koin, sin las entradas de su lista.

## Errores

El procesador antepone `[Kore]`. Cuando hay un símbolo asociado, el mensaje apunta a ese símbolo o a la entrada
anotada. En las tablas, `<X>` y los demás valores entre ángulos representan datos que agrega el procesador.

### Opciones y descubrimiento

| Mensaje | Qué hacer |
|---|---|
| kore.app solo acepta true o false | Usar uno de esos valores. |
| kore.start solo acepta true o false | Usar uno de esos valores. |
| kore.app=false no admite un punto de entrada @Kore | Quitar la opción o la anotación, según el papel del módulo. |
| kore.app=true no admite un punto de entrada @KoreModule | Quitar la entrada de feature o corregir la configuración de app. |
| Una app sin @Kore necesita kore.package para generar koreModules | Pasar un paquete. |
| Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId (lo hace el plugin com.gucodero.kore) o declara @KoreModule | Aplicar el plugin o pasar el id a KSP. |
| kore.moduleId no puede estar vacío | Pasar un id único con algún carácter distinto de un espacio en blanco. |
| Varias pistas tienen el mismo id '`<id>`': `<clases>` | Corregir ids repetidos entre dependencias. |
| Varias pistas tienen el mismo nombre de clase `<clase>`: `<ids>` | Resolver la colisión entre clases generadas de las dependencias. |
| kore.moduleId '`<id>`' entra en conflicto con la pista de '`<otro id>`' (`<clase>`) | Comprobar si el id o la clase generada se repiten, o si una dependencia ya incluye ese id. |
| kore.exclude lista `<id>`, pero no se encontró su pista | Corregir el id o revisar qué dependencias son visibles. |
| kore.exclude no puede quitar `<id>` mientras se incluya `<ids>`: cada una de esas pistas incluye `<id>` | Excluir también las pistas que lo incluyen o recompilarlas sin esa inclusión. |
| @Kore lista `<X>`, pero varias pistas lo declaran: `<ids>` | Resolver la ambigüedad de esa entrada explícita. |

### Avisos de obsolescencia

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| [Kore] modules y @KoreModule están obsoletos: quítalos para descubrir las features | Quitar la lista explícita y las anotaciones `@KoreModule` de las features. | La app tiene una lista explícita en `@Kore(modules = …)`. |
| [Kore] @KoreModule está obsoleto: con kore.moduleId basta con quitarlo | Quitar `@KoreModule` y conservar `kore.moduleId`, que el plugin asigna automáticamente. | Una feature declara `@KoreModule`. |

Estos avisos mantienen el modo explícito disponible en la 0.3.0. La retirada queda para una versión posterior.
`@Kore` sin lista sigue activando el descubrimiento. La [guía](guia.md#migrar-desde-las-entradas-anotadas)
explica cómo migrar.

### Punto de entrada

| Mensaje | Qué hacer |
|---|---|
| Un módulo Gradle tiene un solo punto de entrada (@Kore o @KoreModule), pero hay N | Dejar uno solo |
| @Kore / @KoreModule va sobre una clase concreta, no genérica, con un constructor sin parámetros: se crea con `Clase()` | El punto de entrada es una marca: `class AppKore` |
| @KoreModule `<X>` debe ser pública: la app la lista en @Kore y usa su koinModule | Quitar `internal` o `private` |
| @Kore `<X>` debe ser pública o internal | Quitar `private` |
| @Kore lista `<X>` más de una vez | Dejar una |
| @Kore no puede listarse a sí misma en modules: ahí van los @KoreModule de las features | Quitarla de `modules` |
| @Kore lista `<X>`, pero no se encuentra su manifiesto (`<X>Manifest`): su módulo Gradle tiene que ser una dependencia de la app y correr el procesador de Kore | Agregar el módulo de la feature a las dependencias de la app y `kore-compiler` a su KSP |
| `<X>` usa kore-ktorfit: la app también tiene que depender de kore-ktorfit para validar sus instancias de Ktorfit | Agregar `kore-ktorfit` a la app |

El módulo que define un alias de `@Api` necesita `kore.moduleId` o un punto de entrada. El plugin de Kore
asigna el id automáticamente. Una anotación propia con `@DataSource` puede definirse en un módulo sin id
ni punto de entrada. El requisito se aplica al módulo que la usa para registrar una clase de fuente.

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
| @Api `<X>` (de `<id>`) pide la instancia de Ktorfit "`<n>`", pero ni la app ni sus features la declaran con @KtorfitInstance | Declarar la instancia nombrada en un módulo que se cargue. |
| @Api `<X>` (de `<id>`) pide la instancia de Ktorfit por defecto, pero ni la app ni sus features la declaran con @KtorfitInstance | Declarar una instancia por defecto en un módulo que se cargue. |

En una feature, solo se comprueban sus propias instancias (nombres repetidos, más de una por defecto): una API puede
pedir una instancia que declare la app u otra feature. La comprobación completa la hace la app.
En modo explícito, los mensajes de las APIs propias de la app omiten `(de <id>)`.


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
