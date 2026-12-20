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
- **En la primera ronda de KSP.** Lee las fuentes del módulo y las declaraciones compiladas de sus dependencias.
- **Si hay errores, no genera nada.** Los reporta todos juntos, cada uno sobre el símbolo que lo causa, y la tarea de
  KSP falla.

## Opciones de KSP

El plugin `com.keltam.kore` pasa estas opciones. Si configuras KSP a mano, usa `ksp { arg("clave", "valor") }`.

| Opción | Qué hace | Valor con el plugin |
|---|---|---|
| `kore.moduleId` | Id único del módulo. Si se omite en la app, usa `kore.package`. | Ruta del proyecto Gradle, como `:feature:notes`. |
| `kore.app` | `true` activa la generación y validación de app. `false` impide declarar una entrada `@Kore`. | Pasa `true` para la capa `App` (`app()`) o, sin capa, con `application` o `com.android.application`. Pasa `false` para cualquier otra capa declarada o inferida. Lo omite en módulos sin capa que no son apps. |
| `kore.start` | Acepta `true` o `false`. Por defecto, KSP incluye las dos sobrecargas de `startKore` en `KoreModules.kt` para la app. Con `false` omite esas funciones. | `false` en apps, donde las escribe el plugin. En features se omite. |
| `kore.package` | Paquete para `KoreStart.kt` del plugin y para `koreModules` en apps. KSP requiere el paquete en la app. Las pistas siempre van en `com.keltam.kore.generated`. | `packageName`, `namespace` de Android o `group` de Gradle, en ese orden. |
| `kore.exclude` | Lista de ids separados por comas. Se aplica al descubrimiento de una feature o app. | Los ids de `exclude(…)`. |
| `kore.layer` | Capa del proyecto. `ui` y `app` activan reglas de uso del tema, y `design` activa reglas de declaración. | Nombre de la capa en minúsculas. |
| `kore.design` | Habilita las reglas del [design system](guia.md#el-design-system). | `true` si el build contiene un módulo `design`. |
| `kore.designCheck` | Gravedad de los diagnósticos del design system. | `strict`, `warn` u `off`. Por defecto, `strict`. |

La validación de la firma de `@KoreTheme` es estructural y no depende de `designCheck`.

## Lo que genera

Para cada `@KoreScreen`, KSP busca en el mismo paquete la clase `<X>ViewModel` con `@KoreModel`.
La función se llama `<X>Screen` también en diálogos y hojas, y usa `Stateful<XViewModel> { … }` sin recibir el ViewModel.
La clase puede proceder de otro módulo del classpath. Su nombre calificado aparece en `screens[].viewModel`.

KSP lee `@Description` en la clase de la ruta y publica el texto en `screens[].description`
y en el `inputSchema` del destino. Para `viewModels[].description` usa la primera ruta con
descripción en orden por nombre calificado. Sin descripción, los campos de pantalla y ViewModel
valen `""`. La anotación de cada variante concreta de intent alimenta `intents[].description`
y su `inputSchema`. Las propiedades anotadas describen los campos correspondientes.

Cada archivo empieza con `// Generado por Kore (kore-compiler). No editar.`

| Archivo | Qué declara | Paquete y visibilidad |
|---|---|---|
| `NotesViewModelDispatch.kt`, uno por `@KoreModel` | `suspend fun dispatchNotesViewModelIntent(viewModel, intent)`: un `when` que llama a la `@Action` de cada intent | En el paquete del ViewModel, `internal`. Lo usan el registro y `bindKoreIntents` en los tests. |
| `KoreModule_<id>.kt`, uno por módulo, incluida la app | Un `object KoreModule_<id>` con `@KoreModuleHint` y `val module: Module` | Público, en `com.keltam.kore.generated`. |
| `KoreModules.kt`, en la app | `val koreModules: List<Module>`: primero el módulo de la app y luego los descubiertos, ordenados por id. Con KSP configurado a mano y `kore.start` omitido o en `true`, también declara las dos sobrecargas de `startKore`. | Público, en `kore.package`. |

El plugin genera `KoreStart.kt` por separado. Desde Java y desde un framework Kotlin/Native importado en
Swift mediante Objective-C, el arranque está en `KoreStartKt.startKore()`. Configurando KSP a mano con
`kore.start` omitido, las funciones se declaran en `KoreModulesKt`.

`startKore { … }` aplica la configuración de Koin (logger, `allowOverride`, `androidContext` y propiedades)
antes de cargar `koreModules`. Los módulos adicionales del bloque también se cargan primero. Si un módulo
adicional y Kore registran la misma clave, gana la definición de Kore con la política predeterminada y el
arranque falla con `allowOverride(false)`. Para reemplazar una definición de Kore, llama a
`loadKoinModules(…)` después de `startKore()` o arranca manualmente con `startKoin` y carga el reemplazo al final.

La sobrecarga sin argumentos se emite por separado para poder llamarla desde Swift, que no recibe los valores por defecto
de Kotlin.

El nombre de la pista conserva los alfanuméricos ASCII del id, escribe `_` como `__`, `:` como `_c` y cada
otra unidad UTF-16 como `_x` seguido de cuatro dígitos hexadecimales. Por ejemplo, `:feature:notes` genera
`KoreModule__cfeature_cnotes`. Si el módulo carece de declaraciones de Kore, id y marca de app,
el procesador termina sin generar archivos.

El módulo de Koin tiene, en este orden:

- **Cada `@HttpClientInstance`** como `single<HttpClient> { función(param = get(), …) }`, con
  `named("…")` si tiene nombre. El registro llama a `close()` sobre el cliente al cerrar Koin.
- **`@Single` y `@Factory`** como `single { Clase(…) }` o `factory { Clase(…) }` para clases. Para funciones
  indica el tipo de retorno, como en `single<HttpClient> { httpClient(engine = get()) }`. Si hay nombre, añade el
  qualifier al registro, como en `factory<Formatter>(named("iso")) { isoFormatter() }`.
- **Cada fuente de datos de clase** como `factory { NotesRemoteDS(api = get()) }`. Para una interfaz
  `@RemoteDS`, genera la implementación HTTP y registra una fábrica de la interfaz.
- **Cada `@Repository`** como `factory<NotesRepository> { NotesRepositoryQueued(NotesRepositoryImpl(remote = get()), get()) }`
  si tiene funciones en cola. Si todas pasan directo, la fábrica devuelve `NotesRepositoryImpl(remote = get())`.
- **Cada `@UseCase`** como `factory { AddNoteUC(repository = get()) }`.
- **Cada `@KoreModel`** como `viewModel { ViewModel(param = get(), …).also { it.bindKoreIntents { … } } }`: el
  despacho queda conectado al crearlo. Con `kore-driver` en el classpath del módulo, KSP agrega un encoder JSON
  para los ViewModels con `UiState` anotado con `@Serializable`.
- **La navegación de la app**, si está presente `kore-navigation`, registra los destinos.
- **El driver**, si la app también tiene `kore-driver`, queda en el módulo de la app que carga `koreModules`.
  KSP registra el singleton `KoreNavigation` que usa el ámbito exterior de la UI. Koin construye
  `KoreDriver` con ese acceso compartido, `koreSpec` y el `KoreDriverPolicy` opcional.

Los clientes HTTP se ordenan por nombre, con el cliente por defecto primero. Los demás grupos se ordenan por
el nombre calificado de la interfaz, la clase o la función que genera el registro.

En una clase con `binds`, el último supertipo se agrega con `bind Tipo::class`. Los anteriores se agregan con
`.also { it bind Tipo::class }` para conservar la definición con su tipo original para el enlace siguiente:

```kotlin
single { SystemClock() }.also { it bind Clock::class } bind TimeSource::class
```

Los constructores y las funciones registradas reciben sus argumentos por nombre. Kore emite `get()` o
`getOrNull()` según si el parámetro admite null. Con `@Named("x")` de Kore, emite `get(named("x"))` o
`getOrNull(named("x"))`. Kore también reconoce la primera anotación de nombre corto `Named`, toma su argumento
`value` o el primero disponible y usa el valor si es una cadena de texto. Los parámetros con valor por defecto
se omiten en la llamada. Las funciones se llaman por su nombre y deben carecer de sobrecargas
de primer nivel en su paquete, incluidas las visibles para KSP desde las dependencias.

En `@Single`, `@Factory`, `@HttpClientInstance` y `@Named`, la cadena vacía (`""`) indica que el registro
no tiene calificador. Kore rechaza los nombres formados solo por espacios y conserva los demás sin recortarlos.

El código generado declara el opt-in a `KoreInternalApi` para usar `KoreModuleHint`, `KoreManifest`,
`KoreIntentDecoder`, `koreGraphSpec` y `koreAppSpec`. El plugin hace lo mismo para `startKoreMcp`.
El registro declara `@file:OptIn(KoreInternalApi::class)`. Con más de 50 definiciones, las divide en bloques de
hasta 50, cada uno en su propio `module { }`. El principal usa `includes(…)` para evitar el límite de tamaño
de un método de la JVM.

### Las pistas y la validación entre módulos

KSP lee los `object` compilados con `@KoreModuleHint` en el paquete fijo de las dependencias visibles en el
classpath de compilación. El módulo generado usa `includes(…)` con sus módulos de Koin, ordenados por id. El
`object` conserva la misma instancia de `Module` aunque Koin llegue a ella por dos rutas.

- `id` identifica el módulo e `includes` enumera los ids incluidos directa e indirectamente.
- `httpClients` contiene los nombres declarados con `@HttpClientInstance`, con `""` para el cliente por defecto.
  `httpClientsBy` conserva los ids de origen en el mismo orden.
- `remoteClients` enumera los clientes HTTP que piden las interfaces remotas, con `""` para el cliente por defecto.
  `remoteClientsBy` conserva el nombre calificado de cada interfaz en el mismo orden.
  `remoteClientModules` enumera sus ids de origen en el mismo orden que `remoteClientsBy`.

La app valida que cada interfaz remota encuentre su cliente entre todos los módulos que carga,
incluidas las dependencias indirectas. Solo puede haber un cliente por nombre y uno por defecto.
Los registros que llegan en varias pistas se reúnen por sus datos y su origen. Si la app lista explícitamente una feature sin pista, lee los clientes de
su `@HttpClientManifest`, junto con los nombres que piden sus interfaces remotas. Los módulos excluidos quedan fuera de esa validación. Las pistas excluidas siguen
en el classpath y se comprueban al buscar conflictos de ids y clases.

Con `kore.mcp=true`, el plugin pone `kore-driver` en el classpath del procesador de la app y
de los módulos de presentación que declaran ViewModels. KSP genera encoders para sus estados
`@Serializable`. En el módulo app registra `KoreNavigation` y `KoreDriver` en Koin. El puente
usa ese driver y el ámbito de navegación de la app. En un launcher Android separado, el
arranque depurable obtiene el driver del Koin inicializado por el módulo compartido.

### Las colas de los repositorios

Kore encola las funciones `suspend` de la interfaz de un `@Repository`, incluidas las heredadas.
Las funciones que devuelven `Flow` o un subtipo como `StateFlow` o `SharedFlow` y las funciones sin
`suspend` pasan directo, sin aviso. Las extensiones miembro, las funciones con parámetros de contexto
y las firmas con tipos `T & Any` no se pueden envolver y requieren `@Concurrent`.

Si hay funciones en cola, Kore genera una clase interna como `NotesRepositoryQueued` en el paquete de
la implementación. La clase sobrescribe esas funciones y delega las demás a la implementación. El
módulo generado incluye `koreSyncModule`. Koin carga los módulos incluidos como un conjunto, de modo
que todos los repositorios de una app comparten el mismo `single` de colas.

Por defecto, cada función tiene su propia cola. La clave incluye la interfaz calificada, el nombre de
la función y los tipos de los parámetros, como `com.app.notes.NotesRepository#save(kotlin.String)`.
Las claves de las funciones genéricas incluyen sus cotas para distinguir sobrecargas.
Las anotaciones de `com.keltam.kore.sync` se escriben en la implementación de `@Repository`.

- `@Concurrent` en una sobrescritura hace que la llamada pase directo. En la clase se aplica a todas sus funciones.
- `@QueueKey` en un parámetro añade su valor a la clave. Con varios parámetros anotados, la clave es
  `listOf(base, valor1, valor2, …)` en el orden de la firma. Se aceptan primitivos, `String`, enums, clases
  `data` y `value`, y `data object`, también si son nullables. La igualdad estructural y el hash se
  mantienen durante la llamada y la espera.
- `@SharedQueue(Mutations::class)` usa una base como `shared:com.app.notes.Mutations`, común a las
  funciones que nombran la misma clase marcadora, incluso en otros repositorios. En una misma
  compilación, todas deben usar la misma cantidad y los mismos tipos de parámetros `@QueueKey`
  en el mismo orden, o ninguna clave.

El plugin instala `kore-sync` en todos los módulos donde configura el procesador, incluidas las apps
de un solo módulo y los módulos sin capa. Una llamada que vuelve a entrar en la misma cola y espera
su resultado bloquea el turno. Si una operación necesita hacerlo, puede pasar directo con `@Concurrent`.

## Errores

El procesador antepone `[Kore]`. Cuando hay un símbolo asociado, el mensaje apunta a ese símbolo.
En las tablas, `<X>` y los demás valores entre ángulos representan datos que agrega el procesador.

### Estilo de Kotlin

Estos diagnósticos provienen del compilador y del plugin de Gradle. Consulta la [migración de E3](estilo.md#migrar-argumentos-con-e3).

| Mensaje | Qué hacer |
|---|---|
| E3: nombra el argumento: `<nombre> = …` | Escribe el nombre del parámetro o ejecuta `koreNameArguments` y luego `spotlessApply`. |
| La migración koreNameArguments requiere Kotlin 2.5.x. Versión actual: <versión>. | Ejecuta la migración con Kotlin 2.5.x. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa <versión>. | Usa Kotlin 2.5.x para activar E3 o silencia el aviso con `kore { namedArguments = false }`. | Una vez por build si un módulo solicita E3 con otra versión de Kotlin, incluido el integrado de AGP. |

### Mocks

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Mokkery desactivado: requiere Kotlin 2.5.x, el proyecto usa <versión>. | Usa Kotlin 2.5.x o desactiva los mocks con `kore { mocks = false }`. | Una vez por build si se solicitan mocks con otra versión de Kotlin. |

### Opciones y descubrimiento

| Mensaje | Qué hacer |
|---|---|
| kore.app=false no admite un punto de entrada @Kore | Declarar la entrada en la app. |
| kore.app=true no admite un punto de entrada @KoreModule | Reservar `@KoreModule` para una feature. |
| kore.app solo acepta true o false | Usar uno de esos valores. |
| kore.start solo acepta true o false | Usar uno de esos valores. |
| Una app sin @Kore necesita kore.package para generar koreModules | Configurar `packageName` en el plugin o pasar `kore.package` a KSP. |
| Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId (lo hace el plugin com.keltam.kore) o declara @KoreModule | Aplicar el plugin o pasar el id a KSP. |
| kore.moduleId no puede estar vacío | Pasar un id único con algún carácter distinto de un espacio en blanco. |
| Varias pistas tienen el mismo id '`<id>`': `<clases>` | Corregir ids repetidos entre dependencias. |
| Varias pistas tienen el mismo nombre de clase `<clase>`: `<ids>` | Resolver la colisión entre clases generadas de las dependencias. |
| kore.moduleId '`<id>`' entra en conflicto con la pista de '`<otro id>`' (`<clase>`) | Comprobar si el id o la clase generada se repiten, o si una dependencia ya incluye ese id. |
| kore.exclude lista `<id>`, pero no se encontró su pista | Corregir el id o revisar qué dependencias son visibles. |
| kore.exclude no puede quitar `<id>` mientras se incluya `<ids>`: cada una de esas pistas incluye `<id>` | Excluir también las pistas que lo incluyen o recompilarlas sin esa inclusión. |

### Design system

El detector usa KSP para resolver las declaraciones y un lexer para revisar las expresiones de
las fuentes de la compilación. En Kotlin Multiplatform, el plugin ejecuta esta validación en
`commonMain`. Los diagnósticos ambiguos terminan con «No se pudo determinar la identidad con
certeza.» y se emiten como advertencias. Consulta el [contrato del detector](guia.md#el-design-system).

| Mensaje | Qué hacer |
|---|---|
| @KoreTheme requiere una función @Composable | Agregar `@Composable` a la función. |
| @KoreTheme requiere una función de nivel superior | Declarar la función fuera de clases y objetos. |
| @KoreTheme requiere una función pública | Hacer pública la función para que otros módulos puedan llamarla. |
| @KoreTheme no admite receptor | Quitar el receptor de extensión. |
| @KoreTheme no admite parámetros de tipo | Quitar los parámetros de tipo del tema. |
| @KoreTheme no admite parámetros de contexto | Quitar los parámetros de contexto del tema. |
| @KoreTheme tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre | Darle al tema un nombre único en el paquete, aunque las otras funciones no tengan `@KoreTheme`. |
| @KoreTheme requiere content: @Composable () -> Unit como último parámetro | Terminar la firma con `content: @Composable () -> Unit`. |
| @KoreTheme requiere valores por defecto antes de content | Dar un valor por defecto a cada parámetro anterior a `content`. |
| Solo se admite un @KoreTheme por módulo | Conservar la anotación solo en el tema de la app. |
| `<archivo>`:N La lectura directa de `MaterialTheme.colorScheme` usa el tema de Material. Lee los colores del objeto del tema del design system. | Leer `colors` del tema de marca. |
| `<archivo>`:N La lectura directa de `MaterialTheme.typography` usa el tema de Material. Lee la tipografía del objeto del tema del design system. | Leer `typography` del tema de marca. |
| `<archivo>`:N La lectura directa de `MaterialTheme.shapes` usa el tema de Material. Lee las formas del objeto del tema del design system. | Leer `shapes` del tema de marca. |
| `<archivo>`:N Color(...) fija un color. Usa un color por rol de `<Prefijo>Theme.colors`. | Elegir un color semántico del tema. |
| `<archivo>`:N Color.`<color>` fija un color. Usa un color por rol de `<Prefijo>Theme.colors`. | Elegir un color semántico del tema. |
| `<archivo>`:N isSystemInDarkTheme() consulta el sistema. Lee `<Prefijo>Theme.isDark`. | Consultar el modo efectivo del tema. |
| `<archivo>`:N `<propiedad>` fija una propiedad tipográfica. Usa un rol de `<Prefijo>Theme.typography`. | Elegir un rol tipográfico de la marca. |
| `<archivo>`:N `<forma>`(...) fija una medida. Usa una forma de `<Prefijo>Theme.shapes`. | Elegir una forma con nombre para la pieza. |
| `<archivo>`:N copy(alpha = …) fija una transparencia. Usa un valor de Alpha con nombre. | Mover la transparencia a un valor de `Alpha`. |
| `<archivo>`:N @OutsideTheme requiere un motivo no vacío. Explica por qué la pieza queda fuera del tema. | Añadir el motivo a la excepción. |
| `<archivo>`:N `<clase>` requiere @Immutable. Anota la clase de colores del componente. | Añadir `@Immutable` a la clase. |
| `<archivo>`:N `<clase>` requiere object `<objeto>` con fun colors que devuelva `<clase>`. Declara la fábrica de colores del componente. | Declarar la fábrica con su tipo de retorno exacto. |
| `<archivo>`:N `<X>` recibe `<colores>`. Usa los colores propios del componente, `<clase>`. | Usar la clase de colores del componente. |

### ViewModels

Kore reconoce `@KoinViewModel` por su nombre calificado, en `org.koin.android.annotation` o
`org.koin.core.annotation`. Si KSP no puede resolver la anotación, comprueba el nombre corto.

| Mensaje | Qué hacer |
|---|---|
| @KoreModel va sobre una clase | Ponerla sobre la clase del ViewModel |
| @KoreModel `<X>` debe ser una clase concreta | No puede ser `abstract`, `sealed`, una interfaz ni un `object` |
| @KoreModel `<X>` no puede ser genérica ni inner: Koin la crea con su constructor | Sacarle los parámetros de tipo, o moverla al primer nivel |
| @KoreModel `<X>` debe ser pública o internal: la crea el módulo de Koin generado | Hacer públicos o `internal` el ViewModel y todos sus contenedores. |
| Los @KoreModel `<clases>` generan el mismo archivo `<archivo>`.kt | Renombrar una clase o cambiarla de paquete para distinguir los nombres concatenados. |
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
| La @Action `<X>` no admite parámetros de contexto | Inyectar las dependencias en el constructor del ViewModel. |
| La @Action `<X>` no puede ser de extensión ni genérica | Hacerla una función miembro común |
| La @Action `<X>` no nombra ningún intent | `@Action(Intent::class)` |
| `<I>` en la @Action `<X>` no es un intent de `<Raíz>` | Nombrar intents del sealed del ViewModel |
| El parámetro de la @Action `<X>` debe ser `<T>` | El tipo del intent, o un supertipo común si atiende varios |
| El intent `<I>` tiene más de una @Action en `<X>` | Dejar una |
| Falta la @Action del intent `<I>` en `<X>` | Agregarla, o cubrirlo con la `@Action` de un sealed que lo contenga |
| La @Action de `<I>` nunca se llamaría: ya la atiende la @Action de un sealed que lo contiene | Quitar una de las dos |

### Navegación

| Mensaje | Qué hacer |
|---|---|
| @KoreScreen requiere una función @Composable | Agregar `@Composable` a la función que registra el destino. |
| @KoreScreen no admite parámetros de contexto | Obtener el contexto dentro del composable. |
| @KoreScreen requiere un composable de nivel superior accesible, sin receptor ni parámetros de tipo | Declarar una función de nivel superior pública o internal, sin receptor ni genéricos. |
| @KoreScreen tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre | Darle a la pantalla un nombre único en el paquete y conservar el sufijo `Screen`. |
| @KoreScreen requiere un nombre con el formato `<X>Screen`, con una base no vacía | Usar, por ejemplo, `NotesScreen` para cualquier tipo de destino. |
| @KoreScreen no admite parámetros KoreViewModel. El ViewModel se resuelve por nombre | Quitar el parámetro y usar `Stateful<XViewModel> { … }`. |
| No se encontró `<VM>`. Declara el ViewModel en el mismo paquete que `<pantalla>` | Declarar `<X>ViewModel` en el paquete de `<X>Screen`. |
| El ViewModel `<VM>` debe ser accesible desde el registro generado | Usar una clase pública o interna del módulo. |
| `<VM>` debe ser una clase concreta sin genéricos que extienda KoreViewModel | Declarar una subclase concreta sin parámetros de tipo. |
| Falta @KoreModel en `<VM>` | Anotar el ViewModel con `@KoreModel`. |
| El parámetro `<P>` de @KoreScreen necesita un valor por defecto | Agregar un valor por defecto al parámetro. |
| La ruta de @KoreScreen debe ser accesible desde el registro generado | Declarar un tipo que el registro pueda referenciar. |
| La ruta `<R>` de @KoreScreen debe ser @Serializable | Anotar la ruta y activar la serialización de Kotlin. |
| La ruta `<R>` de @KoreScreen debe ser una clase concreta sin genéricos o un objeto | Usar una clase concreta sin parámetros de tipo ni modificador `inner`, o un objeto. |
| El grafo de @KoreScreen debe ser un objeto KoreGraph accesible | Declarar un objeto que extienda `KoreGraph`. |
| Falta deepLink en @KoreScreen. Usa deepLink = "<patrón>" o KoreScreen.NO_LINK | Declarar el patrón sugerido, adaptarlo o excluir la pantalla con `KoreScreen.NO_LINK`. |
| Patrón deepLink inválido: '<patrón>' | Usar segmentos literales o `{campo}` separados por `/`, sin esquema, host, query ni barra inicial y sin repetir campos. |
| El campo '<campo>' de deepLink no existe en la ruta | Usar el nombre serial de un campo de la ruta. |
| El campo obligatorio de deepLink necesita un nombre serial válido como marcador | Usar un nombre serial que se pueda escribir como `{campo}` en el camino. |
| Faltan campos obligatorios en el camino de deepLink: <campos>. Usa deepLink = "<patrón>" | Agregar cada campo sin valor por defecto al camino como `{campo}`. La query admite los campos con valor por defecto. |
| @WithTransition solo se admite en destinos de tipo Screen | Aplicar la transición a una pantalla. |
| @InShell y @NoShell no se pueden usar en la misma pantalla | Elegir una de las dos anotaciones. |
| @Guarded necesita una clave de guard accesible declarada como objeto | Declarar un objeto accesible que implemente `KoreGuardKey`. |
| @Guarded repite la clave `<X>` en la misma pantalla | Declarar esa clave una vez. |
| @`<Anotación>` necesita una clave de navegación accesible declarada como objeto | Declarar una clave visible del tipo que requiere la anotación. |
| @KoreGuard requiere una clase que implemente Guard | Implementar `Guard` en una clase que Koin pueda construir. |
| @KoreShell no admite parámetros de contexto | Obtener el contexto dentro del composable. |
| @KoreShell requiere una función @Composable de nivel superior con content: @Composable () -> Unit y valores por defecto en los otros parámetros | Ajustar la firma del composable de la Shell. |
| @KoreTransition requiere un objeto accesible que implemente NavTransition | Declarar la implementación como objeto visible. |
| La clave de navegación `<X>` tiene más de una implementación: `<implementaciones>` | Conservar una implementación por clave y reservar las claves incorporadas. |
| Falta la implementación de la clave de navegación `<X>` | Registrar su implementación e incluir el módulo en la app. |
| La ruta `<R>` se registra más de una vez: `<módulos>` | Conservar un destino por clase de ruta. |
| El nombre serial de ruta '`<X>`' es ambiguo: `<rutas>` | Asignar nombres seriales distintos con `@SerialName`. |
| La @Action `<X>` admite un solo Navigator | Declarar un único parámetro `Navigator`. |
| El Navigator de la @Action `<X>` no puede ser anulable | Declarar `Navigator` sin `?`. |
| El Navigator de la @Action `<X>` no puede ser vararg | Quitar `vararg`. |
| El Navigator de la @Action `<X>` debe ir después del intent | Colocarlo al final de la firma. |
| La @Action `<X>` recibe el intent o nada, con un Navigator opcional al final | Ajustar la firma de la acción a esos parámetros. |
| El tipo `<T>` de `<argumento>` en la @Action `<X>` debe ser accesible desde el despacho generado | Hacer visible el tipo declarado en `navigatesTo` o `returnsResult`. |
| La ruta `<R>` de navigatesTo en la @Action `<X>` debe ser @Serializable | Anotar la clase de ruta con `@Serializable`. |
| Falta kore-navigation para generar el registro de Shells, transiciones y guards | Agregar `kore-navigation` al módulo. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Falta kore-navigation: @KoreScreen se publica en el spec sin generar destinos. | Agregar `kore-navigation` al módulo para generar destinos. | El módulo declara pantallas y carece del artefacto de navegación. |
| El UiState de la pantalla no es @Serializable: el driver solo publica su forma. | Anotar el estado con `@Serializable` si se necesitan sus valores en el driver. | El módulo tiene `kore-driver` y la pantalla expuesta usa un estado sin serializer. |

### Intents serializables

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Falta kotlinx-serialization-json en el módulo de `<raíz>`. El despacho por type y JSON queda deshabilitado. | Agregar `kotlinx-serialization-json` al módulo. | La raíz y las variantes concretas son serializables, pero falta la dependencia JSON. |
| La jerarquía de intents `<raíz>` es parcialmente serializable. Falta @Serializable en `<tipos>`. El despacho por type y JSON queda deshabilitado. | Anotar la raíz sellada y todas las variantes concretas con `@Serializable`. | Solo una parte de la jerarquía requerida está anotada. |
| El polimorfismo abierto de `<tipo>` no valida las restricciones de `<subclase>` | Usar una jerarquía sellada serializable para validar las variantes. | KSP ve una subclase con restricciones en el módulo. |

### Restricciones de campos

| Mensaje | Qué hacer |
|---|---|
| `<campo>`: no se puede resolver el tipo del campo con restricciones | Corregir el tipo o sus imports. |
| `<campo>`: @`<Min o Max>` requiere un entero con signo | Usar `Byte`, `Short`, `Int` o `Long`. |
| `<campo>`: @Min debe ser menor o igual que @Max | Ordenar los límites. |
| `<campo>`: @`<DecimalMin o DecimalMax>` requiere un Float o Double | Usar `Float` o `Double`. |
| `<campo>`: @`<DecimalMin o DecimalMax>` requiere un límite finito | Usar un valor finito. |
| `<campo>`: @DecimalMin debe ser menor o igual que @DecimalMax | Ordenar los límites. |
| `<campo>`: @`<Length, Pattern o NotBlank>` requiere un String | Aplicar la anotación a un `String`. |
| `<campo>`: @Size requiere una lista o set | Aplicar la anotación a una lista o un set. |
| `<campo>`: @`<Length o Size>` requiere límites no negativos y min ≤ max | Usar límites no negativos y ordenados. |
| `<campo>`: @Pattern requiere @Length(max = …) en el mismo campo; por ejemplo, @Length(max = 100) | Agregar un máximo explícito. |
| `<campo>`: @Pattern contiene una regex inválida o fuera del subconjunto común de Kotlin Regex y ECMA-262 | Corregir la sintaxis y usar el subconjunto admitido. |
| `<campo>`: @Pattern contiene una regex con riesgo de backtracking catastrófico: grupo cuantificado con cuantificadores internos o alternativas que pueden solaparse | Acotar la repetición externa o simplificar el grupo. |

### Clientes HTTP de Ktor

Activa `networking()` en el módulo que declara funciones `@HttpClientInstance`. Cada función
debe ser de primer nivel, pública o `internal`, sin sobrecargas, receptor, parámetros de tipo
ni suspensión, y devolver un `io.ktor.client.HttpClient` no nulo. Kore resuelve los parámetros
obligatorios en Koin, respeta `@Named` y deja que Kotlin aplique los valores por defecto.
El nombre vacío registra el cliente sin calificador. Un nombre formado solo por espacios produce
un error de compilación. Un nombre válido no vacío usa `named(name)`. La app comprueba que cada nombre
y el cliente por defecto aparezcan una sola vez en el conjunto que carga. Las pistas y el manifiesto de la feature
guardan los registros para esa comprobación.

| Diagnóstico | Cómo resolverlo |
|---|---|
| @HttpClientInstance va sobre una función que devuelve HttpClient | Anotar la función que crea el cliente |
| @HttpClientInstance `<X>` debe ser una función de primer nivel | Moverla fuera de la clase o del objeto |
| @HttpClientInstance `<X>` debe ser pública o internal: la llama el módulo de Koin generado | Darle visibilidad pública o interna |
| @HttpClientInstance `<X>` no admite parámetros de contexto | Declarar las dependencias como parámetros ordinarios. |
| @HttpClientInstance `<X>` no puede ser de extensión ni genérica | Quitar el receptor y los parámetros de tipo |
| @HttpClientInstance `<X>` no puede ser suspend: Koin la llama desde un bloque sin suspensión | Crear el cliente desde una función sin suspensión |
| @HttpClientInstance `<X>` debe devolver HttpClient | Devolver el tipo de Ktor sin nulabilidad |
| @HttpClientInstance `<X>` tiene sobrecargas | Darle un nombre único en el paquete |
| El HttpClient por defecto se declara más de una vez: … | Dar un nombre a los demás clientes |
| El HttpClient con nombre "`<n>`" se declara más de una vez: … | Cambiar uno de los nombres que enumera el diagnóstico |

### Fuentes remotas HTTP

Activa `networking()` en el módulo de datos. Una interfaz accesible pública o `internal`,
sin genéricos ni propiedades, se llama `<Base>RemoteDS`. Cada función abstracta es
`suspend`, declara un método HTTP y devuelve `NetworkOutput<T>` o su tipo expandido,
`Output<T, NetworkError>`. Las funciones con implementación se heredan como helpers.

```kotlin
@RemoteDS(client = "notes")
interface NotesRemoteDS {
    @Get("notes/{id}")
    @Headers("Accept: application/json")
    suspend fun note(@Path id: String, @Query tag: List<String>?): NetworkOutput<Note>

    @Post("notes")
    suspend fun create(@Body draft: DraftNote): NetworkOutput<Note>
}

@Serializable
data class NoteDto(val text: String)

@DtoMapper
fun NoteDto.toNote(): Note = Note(text)

@DtoMapper
fun DraftNote.toDraftNoteDto(): DraftNoteDto = DraftNoteDto(text)
```

Kore escribe `internal class NotesRemoteDSImpl` en el paquete de la interfaz y registra
`factory<NotesRemoteDS> { NotesRemoteDSImpl(get(named("notes")), getOrNull()) }`.
Para una interfaz anidada, Kore concatena los nombres simples con guiones bajos,
como `Outer_NotesRemoteDSImpl`. El cliente se declara con `@HttpClientInstance("notes")`
en un módulo que la app carga. Con `@RemoteDS` sin nombre, la fábrica pide el cliente
declarado con `@HttpClientInstance` sin nombre. La app valida ambos requisitos al leer
las pistas y los manifiestos. Una clase anotada sigue el registro por constructor.

- `@Get`, `@Post`, `@Put`, `@Patch`, `@Delete`. Método y ruta relativa a la URL base de Ktor, sin `/` inicial.
- `@Path`. Sustituye cada marcador `{nombre}` por un valor codificado como segmento.
- `@Query`. Añade un valor a la query, repite el nombre por cada elemento de un `Iterable` y omite parámetros nulos.
- `@Header`. Añade una cabecera dinámica si el parámetro tiene valor.
- `@Headers`. Añade las cabeceras fijas de la función con el formato `"Nombre: valor"`.
- `@Body`. Envía un cuerpo JSON con el plugin ContentNegotiation del cliente.
- `@Url`. Usa una URL completa como `String` o `Url`. La anotación de método lleva una ruta vacía.

`@Path`, `@Query` y `@Header` usan el nombre del parámetro de Kotlin si se omite su argumento.
Kore envuelve la petición en `safeApiCall` con el `NetworkErrorMapper` opcional de Koin.
Comprueba el estado antes de decodificar la respuesta. Para `NetworkOutput<Unit>`, omite la
decodificación.

El Kore spec v4 publica el nombre del cliente en `apis[].client`. La CLI también lee v2 y v3.

`@DtoMapper` marca una extensión pública o `internal` de primer nivel y del mismo módulo
que la interfaz. Su nombre es `to<NombreSimpleDelRetorno>`. Por ejemplo, una extensión que
devuelve `Page<Note>` se llama `toPage`. La función carece de parámetros de valor, de tipo
y de contexto, y se ejecuta sin suspensión. La coincidencia compara los tipos completos.

- Para `NetworkOutput<T>`, Kore busca mappers que devuelven `T` y cuyo receptor
  es serializable. Para `List<T>`, busca primero un mapper de la lista y luego uno
  de `T` para cada elemento. Con un mapper compatible, Kore decodifica el receptor
  y aplica el mapper. Sin candidatos, decodifica directamente el tipo declarado si
  es serializable.
- Para `@Body`, Kore busca mappers cuyo receptor coincide con el tipo del parámetro
  y cuyo retorno es serializable. Con un mapper compatible, envía el retorno. Sin
  candidatos, envía directamente el tipo declarado si es serializable.
- El mapper compatible tiene prioridad aunque el tipo declarado sea serializable.
  Si hay varios candidatos en la misma búsqueda, Kore informa la ambigüedad y enumera sus firmas.
- Para un cuerpo, una respuesta o un elemento de lista anulable, Kore busca por su tipo
  no nulo y aplica el mapper con `?.let`. Un cuerpo nulo se envía como JSON `null`.
- Los tipos que viajan por JSON incluyen clases `@Serializable`, enums, primitivos y
  colecciones `List`, `Set` y `Map` con argumentos serializables. En el nivel superior,
  Kore pasa `String` y `ByteArray` por un árbol JSON para que ContentNegotiation del cliente
  los procese como cadena JSON y arreglo de bytes, respectivamente.
- Los fallos de un mapper de DTO producen `NetworkError.Serialization`. La cancelación se propaga.
  Si la cadena de causas contiene un `Error`, se propaga la excepción original, salvo cuando ese
  `Error` es el envoltorio de un rechazo de `fetch` en Web. Consulta
  [Resultados y errores](https://docs.keltam.com/kore/guias/red/#resultados-y-errores).

| Diagnóstico | Cómo resolverlo |
|---|---|
| @RemoteDS `<X>` necesita kore-networking. Activa networking() en el plugin de Kore | Activar `networking()`. |
| @RemoteDS `<X>` debe llamarse <Base>RemoteDS | Dar el sufijo `RemoteDS` a la interfaz. |
| @RemoteDS `<X>` requiere una interfaz pública o internal accesible y sin genéricos | Declarar una interfaz accesible sin parámetros de tipo. |
| @RemoteDS `<X>` no admite propiedades | Declarar operaciones mediante funciones. |
| @RemoteDS `<X>` solo admite client en una interfaz | Quitar `client` de la clase. |
| @RemoteDS `<X>` debe ser suspend | Declarar la función con `suspend`. |
| @RemoteDS `<X>` requiere una función accesible, sin receptor, genéricos ni parámetros de contexto | Ajustar la firma del contrato. |
| @RemoteDS `<X>` requiere exactamente una anotación de método HTTP | Elegir un método HTTP. |
| @RemoteDS `<X>` debe devolver NetworkOutput<T> | Usar `NetworkOutput<T>` o `Output<T, NetworkError>`. |
| @RemoteDS `<X>` requiere parámetros con nombre | Declarar los nombres de los parámetros. |
| @RemoteDS `<X>` el parámetro `<p>` requiere exactamente una anotación HTTP de parámetro | Elegir una entre `@Path`, `@Query`, `@Header`, `@Body` y `@Url`. |
| @RemoteDS `<X>` no puede resolver el tipo de `<p>` | Resolver el tipo del parámetro en el módulo. |
| @RemoteDS `<X>` el parámetro `<p>` no admite vararg | Usar un parámetro regular. Para `@Query` se admite un `Iterable`. |
| @RemoteDS `<X>` @Path requiere un parámetro no nulo | Quitar la nulabilidad del segmento. |
| @RemoteDS `<X>` @Url requiere un String o Url no nulo | Usar uno de esos tipos para la URL dinámica. |
| @RemoteDS `<X>` @Header tiene un nombre inválido: `<nombre>` | Usar un nombre de cabecera HTTP válido. |
| @RemoteDS `<X>` admite un solo @Url | Conservar un parámetro de URL dinámica. |
| @RemoteDS `<X>` @Url requiere una ruta vacía | Omitir la ruta del método HTTP. |
| @RemoteDS `<X>` una ruta vacía requiere @Url | Declarar una ruta relativa o una URL dinámica. |
| @RemoteDS `<X>` requiere una ruta relativa a la URL base, sin / inicial | Usar una ruta como `notes/{id}`. |
| @RemoteDS `<X>` requiere una ruta HTTP relativa con marcadores {nombre} | Mover la URL completa a `@Url` y los parámetros de consulta a `@Query`. |
| @RemoteDS `<X>` repite un nombre de @Path | Usar un parámetro por marcador. |
| @RemoteDS `<X>` tiene marcadores sin @Path: … | Añadir el parámetro que reemplaza cada marcador. |
| @RemoteDS `<X>` tiene @Path sin marcador: … | Añadir los marcadores a la ruta o ajustar los parámetros. |
| @RemoteDS `<X>` admite un solo @Body | Agrupar los campos del cuerpo en un DTO. |
| @RemoteDS `<X>` @Get no admite @Body | Usar parámetros de consulta o un método que admita cuerpo. |
| @RemoteDS `<X>` @Delete no admite @Body | Usar parámetros de ruta o un método que admita cuerpo. |
| @RemoteDS `<X>` tiene un @Headers mal formado: `<cabecera>`. Usa "Nombre: valor" | Ajustar el formato y el nombre de la cabecera fija. |
| @RemoteDS `<X>` requiere un @Body serializable. Declara @DtoMapper fun … con retorno serializable | Usar un tipo serializable o convertir el cuerpo con un mapper. |
| @RemoteDS `<X>` requiere una respuesta serializable. Declara @DtoMapper fun … con receptor serializable | Usar un tipo serializable o convertir la respuesta con un mapper. |
| @RemoteDS `<X>` tiene un @DtoMapper de respuesta ambiguo: … | Conservar un mapper para ese retorno exacto. |
| @RemoteDS `<X>` tiene un @DtoMapper de cuerpo ambiguo: … | Conservar un mapper para ese receptor exacto. |
| @RemoteDS `<X>` pide el HttpClient por defecto (de `<id>`), pero ni la app ni sus features lo declaran con @HttpClientInstance | Registrar el cliente por defecto o seleccionar un cliente con nombre. |
| @RemoteDS `<X>` pide el HttpClient con nombre "`<n>`" (de `<id>`), pero ni la app ni sus features lo declaran con @HttpClientInstance | Registrar el cliente solicitado en un módulo que cargue la app. |

### Mappers DTO

| Mensaje | Qué hacer |
|---|---|
| @DtoMapper `<X>` debe ser una extensión de primer nivel pública o internal, sin parámetros, genéricos ni suspend | Ajustar la función a la firma de mapper. |
| @DtoMapper `<X>` requiere tipos de receptor y retorno resueltos | Resolver ambos tipos en el módulo. |
| @DtoMapper `<X>` debe llamarse `<nombre>` | Usar `to` seguido del nombre simple del retorno. |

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
| @Concurrent `<X>` va en una implementación @Repository | Mover la anotación a la implementación del repositorio o su función. |
| @QueueKey `<X>` va en una implementación @Repository | Aplicar la anotación a un parámetro de una sobrescritura del repositorio. |
| @SharedQueue `<X>` va en una implementación @Repository | Aplicar la anotación a una sobrescritura del repositorio. |
| @Concurrent `<X>` debe sobrescribir una función de `<repositorio>` | Aplicar la anotación a una sobrescritura del contrato. |
| @QueueKey `<X>` debe sobrescribir una función de `<repositorio>` | Aplicar la anotación a una sobrescritura del contrato. |
| @SharedQueue `<X>` debe sobrescribir una función de `<repositorio>` | Aplicar la anotación a una sobrescritura del contrato. |
| @Concurrent `<X>` sobra: la función ya pasa directo | Quitar la anotación redundante. |
| @QueueKey `<X>` requiere una función en cola | Usar la anotación en un parámetro de una función en cola. |
| @SharedQueue `<X>` requiere una función en cola | Usar la anotación en una función en cola. |
| @QueueKey `<X>`(`<p>`) requiere un tipo con igualdad estructural | Usar un tipo admitido y conservar su igualdad y hash durante la llamada. |
| @SharedQueue `<X>` necesita una clase marcadora con nombre calificado | Declarar un tipo marcador con nombre calificado. |
| @SharedQueue `<X>`: las funciones con `<marcador>` comparten cola solo si usan los mismos @QueueKey (cantidad y tipos en el mismo orden) o ninguno | Alinear la cantidad y los tipos de las claves en orden. |
| @Repository `<X>` necesita kore-sync: aplica el plugin de Kore o agrega kore-sync al classpath. @Concurrent saca la función de la cola | Aplicar el plugin o agregar el artefacto al classpath. |
| @Repository `<X>` tiene una firma que Kore no puede reproducir: marca la función con @Concurrent | Marcar la función con `@Concurrent`. |
| @Repository `<X>` no puede generar `<tipo>`: … | Resolver el conflicto con el nombre del envoltorio generado. |

### Fuentes de datos

El módulo que registra una fuente de datos necesita un id. La anotación propia con `@DataSource` puede declararse en un módulo aparte sin id.

| Mensaje | Qué hacer |
|---|---|
| La anotación @DataSource `<X>` debe terminar en DS | Darle a la anotación el sufijo `DS` |
| `<X>` lleva más de una anotación de fuente de datos: `<anotaciones>` | Dejar una |
| La fuente de datos `<X>` debe terminar en `<sufijo>` | Terminar el nombre de la clase con el nombre de la anotación |

### Calificadores de Koin

| Mensaje | Qué hacer |
|---|---|
| @Single: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre | Omitir `name` o indicar un nombre con al menos un carácter distinto de un espacio. |
| @Factory: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre | Omitir `name` o indicar un nombre con al menos un carácter distinto de un espacio. |
| @HttpClientInstance: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre | Omitir `name` para el cliente por defecto o indicar un nombre válido. |
| @Named: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre | Quitar `@Named` para pedir la dependencia sin nombre o indicar el nombre del registro. |

### `@Single` y `@Factory`

En estas tablas, `<registro>` representa la anotación seguida por el nombre de la declaración
(por ejemplo, `@Single ejemplo.Cliente`).

| Mensaje | Qué hacer |
|---|---|
| `<registro>`: `<tipo>` en binds debe ser un supertipo de la clase | Dejar solo supertipos de la clase en `binds` |
| `<registro>` debe ser una función de primer nivel | Moverla al primer nivel del archivo |
| `<registro>` debe ser pública o internal: la llama el módulo de Koin generado | Quitar `private` |
| @Single `<X>` no admite parámetros de contexto | Declarar las dependencias como parámetros ordinarios. |
| @Factory `<X>` no admite parámetros de contexto | Declarar las dependencias como parámetros ordinarios. |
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
las interfaces de repositorio y de fuentes remotas, los ViewModels, las clases de casos de uso y de fuentes, las definiciones
sin capa con sus `binds` y retornos, y los clientes HTTP. Al compilar la app, Kore también
comprueba los duplicados entre módulos para `@HttpClientInstance`. Los clientes
`HttpClient` que la app registra con `@Single` o `@Factory` se comprueban solo dentro del módulo que los declara,
igual que los demás registros generales.

| Mensaje | Qué hacer |
|---|---|
| `<X>` lleva más de una anotación de registro de Kore: `<anotaciones>` | Dejar una anotación de registro |
| `<X>` tiene `<anotaciones>` de Kore y @Single de Koin Annotations: quedaría registrada dos veces en Koin | Quitar el @Single de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @Factory de Koin Annotations: quedaría registrada dos veces en Koin | Quitar el @Factory de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @KoinViewModel de Koin Annotations: quedaría registrada dos veces en Koin | Quitar @KoinViewModel. Con @KoreModel se usa el mensaje de la tabla de ViewModels |
| `<X>` y `<otras declaraciones>` registran `<tipo>` (`<qualifier>`) en Koin: quedaría solo una | Dejar un solo registro o distinguirlos con nombres donde la anotación lo permita |

`<qualifier>` vale `sin name` o `con name = "<nombre>"`. Las anotaciones `@Single` y `@Factory` de Koin
Annotations se identifican por su nombre calificado en `org.koin.core.annotation`.
