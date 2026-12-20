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
| E3: nombra el argumento: `<nombre> = …` <!-- kore-d0001 kore-d6f98a595e27 --> | Escribe el nombre del parámetro o ejecuta `koreNameArguments` y luego `spotlessApply`. |
| La migración koreNameArguments requiere Kotlin 2.5.x. Versión actual: <versión>. <!-- kore-d0002 kore-ff4875945af7 --> | Ejecuta la migración con Kotlin 2.5.x. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa <versión>. <!-- kore-d0003 kore-6cf9421c2027 --> | Usa Kotlin 2.5.x para activar E3 o silencia el aviso con `kore { namedArguments = false }`. | Una vez por build si un módulo solicita E3 con otra versión de Kotlin, incluido el integrado de AGP. |

### Mocks

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Mokkery desactivado: requiere Kotlin 2.5.x, el proyecto usa <versión>. <!-- kore-d0004 kore-38f30eb12d37 --> | Usa Kotlin 2.5.x o desactiva los mocks con `kore { mocks = false }`. | Una vez por build si se solicitan mocks con otra versión de Kotlin. |

### Opciones y descubrimiento

| Mensaje | Qué hacer |
|---|---|
| kore.app=false no admite un punto de entrada @Kore <!-- kore-d0005 kore-fd3bc8e07c96 --> | Declarar la entrada en la app. |
| kore.app=true no admite un punto de entrada @KoreModule <!-- kore-d0006 kore-47a5732bea10 --> | Reservar `@KoreModule` para una feature. |
| kore.app solo acepta true o false <!-- kore-d0007 kore-babf1273a2df --> | Usar uno de esos valores. |
| kore.start solo acepta true o false <!-- kore-d0008 kore-200736c68537 --> | Usar uno de esos valores. |
| Una app sin @Kore necesita kore.package para generar koreModules <!-- kore-d0009 kore-cf90b99fd723 --> | Configurar `packageName` en el plugin o pasar `kore.package` a KSP. |
| Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId (lo hace el plugin com.keltam.kore) o declara @KoreModule <!-- kore-d0010 kore-1e76e57b4aee --> | Aplicar el plugin o pasar el id a KSP. |
| kore.moduleId no puede estar vacío <!-- kore-d0011 kore-4a37db5db00e --> | Pasar un id único con algún carácter distinto de un espacio en blanco. |
| Varias pistas tienen el mismo id '`<id>`': `<clases>` <!-- kore-d0012 kore-3c961eb90295 --> | Corregir ids repetidos entre dependencias. |
| Varias pistas tienen el mismo nombre de clase `<clase>`: `<ids>` <!-- kore-d0013 kore-0fcede5bd171 --> | Resolver la colisión entre clases generadas de las dependencias. |
| kore.moduleId '`<id>`' entra en conflicto con la pista de '`<otro id>`' (`<clase>`) <!-- kore-d0014 kore-85308f24c635 --> | Comprobar si el id o la clase generada se repiten, o si una dependencia ya incluye ese id. |
| kore.exclude lista `<id>`, pero no se encontró su pista <!-- kore-d0015 kore-2c4849c3f93a --> | Corregir el id o revisar qué dependencias son visibles. |
| kore.exclude no puede quitar `<id>` mientras se incluya `<ids>`: cada una de esas pistas incluye `<id>` <!-- kore-d0016 kore-4a9ce94887ce --> | Excluir también las pistas que lo incluyen o recompilarlas sin esa inclusión. |

### Design system

El detector usa KSP para resolver las declaraciones y un lexer para revisar las expresiones de
las fuentes de la compilación. En Kotlin Multiplatform, el plugin ejecuta esta validación en
`commonMain`. Los diagnósticos ambiguos terminan con «No se pudo determinar la identidad con
certeza.» y se emiten como advertencias. Consulta el [contrato del detector](guia.md#el-design-system).

| Mensaje | Qué hacer |
|---|---|
| @KoreTheme requiere una función @Composable <!-- kore-d0017 kore-dc44983620fc --> | Agregar `@Composable` a la función. |
| @KoreTheme requiere una función de nivel superior <!-- kore-d0018 kore-efb58a389b09 --> | Declarar la función fuera de clases y objetos. |
| @KoreTheme requiere una función pública <!-- kore-d0019 kore-f1146ab7b26a --> | Hacer pública la función para que otros módulos puedan llamarla. |
| @KoreTheme no admite receptor <!-- kore-d0020 kore-141119db06fd --> | Quitar el receptor de extensión. |
| @KoreTheme no admite parámetros de tipo <!-- kore-d0021 kore-4432852b89a1 --> | Quitar los parámetros de tipo del tema. |
| @KoreTheme no admite parámetros de contexto <!-- kore-d0022 kore-be7d54fa5faf --> | Quitar los parámetros de contexto del tema. |
| @KoreTheme tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre <!-- kore-d0023 kore-6e1b2851edcf --> | Darle al tema un nombre único en el paquete, aunque las otras funciones no tengan `@KoreTheme`. |
| @KoreTheme requiere content: @Composable () -> Unit como último parámetro <!-- kore-d0024 kore-d1c1a0232a34 --> | Terminar la firma con `content: @Composable () -> Unit`. |
| @KoreTheme requiere valores por defecto antes de content <!-- kore-d0025 kore-a411d4aeb40b --> | Dar un valor por defecto a cada parámetro anterior a `content`. |
| Solo se admite un @KoreTheme por módulo <!-- kore-d0026 kore-44e6fb228970 --> | Conservar la anotación solo en el tema de la app. |
| `<archivo>`:N La lectura directa de `MaterialTheme.colorScheme` usa el tema de Material. Lee los colores del objeto del tema del design system. <!-- kore-d0027 kore-6ff2ed0946a9 --> | Leer `colors` del tema de marca. |
| `<archivo>`:N La lectura directa de `MaterialTheme.typography` usa el tema de Material. Lee la tipografía del objeto del tema del design system. <!-- kore-d0028 kore-37b7bffd2eff --> | Leer `typography` del tema de marca. |
| `<archivo>`:N La lectura directa de `MaterialTheme.shapes` usa el tema de Material. Lee las formas del objeto del tema del design system. <!-- kore-d0029 kore-0a08d12ba018 --> | Leer `shapes` del tema de marca. |
| `<archivo>`:N Color(...) fija un color. Usa un color por rol de `<Prefijo>Theme.colors`. <!-- kore-d0030 kore-dc217e7b8416 --> | Elegir un color semántico del tema. |
| `<archivo>`:N Color.`<color>` fija un color. Usa un color por rol de `<Prefijo>Theme.colors`. <!-- kore-d0031 kore-86e514881d7c --> | Elegir un color semántico del tema. |
| `<archivo>`:N isSystemInDarkTheme() consulta el sistema. Lee `<Prefijo>Theme.isDark`. <!-- kore-d0032 kore-386a0b6a6853 --> | Consultar el modo efectivo del tema. |
| `<archivo>`:N `<propiedad>` fija una propiedad tipográfica. Usa un rol de `<Prefijo>Theme.typography`. <!-- kore-d0033 kore-ef33719a5bd5 --> | Elegir un rol tipográfico de la marca. |
| `<archivo>`:N `<forma>`(...) fija una medida. Usa una forma de `<Prefijo>Theme.shapes`. <!-- kore-d0034 kore-49486c97f47b --> | Elegir una forma con nombre para la pieza. |
| `<archivo>`:N copy(alpha = …) fija una transparencia. Usa un valor de Alpha con nombre. <!-- kore-d0035 kore-4c0c125c7409 --> | Mover la transparencia a un valor de `Alpha`. |
| `<archivo>`:N @OutsideTheme requiere un motivo no vacío. Explica por qué la pieza queda fuera del tema. <!-- kore-d0036 kore-34f455aeaff9 --> | Añadir el motivo a la excepción. |
| `<archivo>`:N `<clase>` requiere @Immutable. Anota la clase de colores del componente. <!-- kore-d0037 kore-b863f547e18f --> | Añadir `@Immutable` a la clase. |
| `<archivo>`:N `<clase>` requiere object `<objeto>` con fun colors que devuelva `<clase>`. Declara la fábrica de colores del componente. <!-- kore-d0038 kore-2542ad53d638 --> | Declarar la fábrica con su tipo de retorno exacto. |
| `<archivo>`:N `<X>` recibe `<colores>`. Usa los colores propios del componente, `<clase>`. <!-- kore-d0039 kore-fd87f8a4ecf7 --> | Usar la clase de colores del componente. |

### ViewModels

Kore reconoce `@KoinViewModel` por su nombre calificado, en `org.koin.android.annotation` o
`org.koin.core.annotation`. Si KSP no puede resolver la anotación, comprueba el nombre corto.

| Mensaje | Qué hacer |
|---|---|
| @KoreModel va sobre una clase <!-- kore-d0040 kore-1ef96f4c2d74 --> | Ponerla sobre la clase del ViewModel |
| @KoreModel `<X>` debe ser una clase concreta <!-- kore-d0041 kore-e75f909616e3 --> | No puede ser `abstract`, `sealed`, una interfaz ni un `object` |
| @KoreModel `<X>` no puede ser genérica ni inner: Koin la crea con su constructor <!-- kore-d0042 kore-b710c95aac2a --> | Sacarle los parámetros de tipo, o moverla al primer nivel |
| @KoreModel `<X>` debe ser pública o internal: la crea el módulo de Koin generado <!-- kore-d0043 kore-91e827137ee4 --> | Hacer públicos o `internal` el ViewModel y todos sus contenedores. |
| Los @KoreModel `<clases>` generan el mismo archivo `<archivo>`.kt <!-- kore-d0044 kore-59ba87713574 --> | Renombrar una clase o cambiarla de paquete para distinguir los nombres concatenados. |
| `<X>` tiene @KoreModel y @KoinViewModel: quedaría registrado dos veces en Koin. Quita @KoinViewModel <!-- kore-d0045 kore-ce078add25da --> | Dejar solo `@KoreModel` |
| @KoreModel `<X>` debe extender KoreViewModel <!-- kore-d0046 kore-ad05353d53fb --> | Extender `KoreViewModel<S, I, E>` |
| No se pudo leer el intent (el segundo tipo de KoreViewModel) de `<X>` <!-- kore-d0047 kore-a5c28ded1c55 --> | El tipo `I` no resuelve: suele ser un import que falta |
| El intent `<I>` de `<X>` debe ser sealed <!-- kore-d0048 kore-4a12d2906358 --> | Declararlo `sealed interface` (o `sealed class`) |
| @KoreModel `<X>` necesita un constructor primario: con él lo crea Koin <!-- kore-d0049 kore-2bf03b2a06c2 --> | Declarar uno |
| El constructor de @KoreModel `<X>` debe ser público o internal: lo llama el módulo de Koin generado <!-- kore-d0050 kore-cc465f24a24e --> | Quitar `private` del constructor |

### Acciones

| Mensaje | Qué hacer |
|---|---|
| La @Action `<X>` no está en una clase con @KoreModel: nadie la llamaría <!-- kore-d0051 kore-e96a0cf05fd6 --> | Moverla al ViewModel, o anotarlo con `@KoreModel` |
| La @Action `<X>` debe ser pública (ni internal ni private): la llama el código generado <!-- kore-d0052 kore-e5a06f296d8c --> | Quitar el modificador |
| La @Action `<X>` no admite parámetros de contexto <!-- kore-d0053 kore-00de6afc00ed --> | Inyectar las dependencias en el constructor del ViewModel. |
| La @Action `<X>` no puede ser de extensión ni genérica <!-- kore-d0054 kore-56252b827211 --> | Hacerla una función miembro común |
| La @Action `<X>` no nombra ningún intent <!-- kore-d0055 kore-225aacefb418 --> | `@Action(Intent::class)` |
| `<I>` en la @Action `<X>` no es un intent de `<Raíz>` <!-- kore-d0056 kore-cbee0e5ac020 --> | Nombrar intents del sealed del ViewModel |
| El parámetro de la @Action `<X>` debe ser `<T>` <!-- kore-d0057 kore-46c48ac018c0 --> | El tipo del intent, o un supertipo común si atiende varios |
| El intent `<I>` tiene más de una @Action en `<X>` <!-- kore-d0058 kore-477522dd77f8 --> | Dejar una |
| Falta la @Action del intent `<I>` en `<X>` <!-- kore-d0059 kore-cc8848be5a3a --> | Agregarla, o cubrirlo con la `@Action` de un sealed que lo contenga |
| La @Action de `<I>` nunca se llamaría: ya la atiende la @Action de un sealed que lo contiene <!-- kore-d0060 kore-56018a5c1652 --> | Quitar una de las dos |

### Navegación

| Mensaje | Qué hacer |
|---|---|
| @KoreScreen requiere una función @Composable <!-- kore-d0061 kore-f168c2e6cab7 --> | Agregar `@Composable` a la función que registra el destino. |
| @KoreScreen no admite parámetros de contexto <!-- kore-d0062 kore-58618dc3a377 --> | Obtener el contexto dentro del composable. |
| @KoreScreen requiere un composable de nivel superior accesible, sin receptor ni parámetros de tipo <!-- kore-d0063 kore-48282effe942 --> | Declarar una función de nivel superior pública o internal, sin receptor ni genéricos. |
| @KoreScreen tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre <!-- kore-d0064 kore-2d59c0a02c71 --> | Darle a la pantalla un nombre único en el paquete y conservar el sufijo `Screen`. |
| @KoreScreen requiere un nombre con el formato `<X>Screen`, con una base no vacía <!-- kore-d0065 kore-64abb1cc12ba --> | Usar, por ejemplo, `NotesScreen` para cualquier tipo de destino. |
| @KoreScreen no admite parámetros KoreViewModel. El ViewModel se resuelve por nombre <!-- kore-d0066 kore-f7bf057dec92 --> | Quitar el parámetro y usar `Stateful<XViewModel> { … }`. |
| No se encontró `<VM>`. Declara el ViewModel en el mismo paquete que `<pantalla>` <!-- kore-d0067 kore-e857484405e7 --> | Declarar `<X>ViewModel` en el paquete de `<X>Screen`. |
| El ViewModel `<VM>` debe ser accesible desde el registro generado <!-- kore-d0068 kore-a80f59a7ec07 --> | Usar una clase pública o interna del módulo. |
| `<VM>` debe ser una clase concreta sin genéricos que extienda KoreViewModel <!-- kore-d0069 kore-e9d7fba195b3 --> | Declarar una subclase concreta sin parámetros de tipo. |
| Falta @KoreModel en `<VM>` <!-- kore-d0070 kore-83b02cd4c9a5 --> | Anotar el ViewModel con `@KoreModel`. |
| El parámetro `<P>` de @KoreScreen necesita un valor por defecto <!-- kore-d0071 kore-e8e9d82bfa85 --> | Agregar un valor por defecto al parámetro. |
| La ruta de @KoreScreen debe ser accesible desde el registro generado <!-- kore-d0072 kore-3d719a0a257b --> | Declarar un tipo que el registro pueda referenciar. |
| La ruta `<R>` de @KoreScreen debe ser @Serializable <!-- kore-d0073 kore-573bf12d143e --> | Anotar la ruta y activar la serialización de Kotlin. |
| La ruta `<R>` de @KoreScreen debe ser una clase concreta sin genéricos o un objeto <!-- kore-d0074 kore-f0b9f28c2b50 --> | Usar una clase concreta sin parámetros de tipo ni modificador `inner`, o un objeto. |
| El grafo de @KoreScreen debe ser un objeto KoreGraph accesible <!-- kore-d0075 kore-672b1ee68f58 --> | Declarar un objeto que extienda `KoreGraph`. |
| Falta deepLink en @KoreScreen. Usa deepLink = "<patrón>" o KoreScreen.NO_LINK <!-- kore-d0076 kore-4bdce13c6ea6 --> | Declarar el patrón sugerido, adaptarlo o excluir la pantalla con `KoreScreen.NO_LINK`. |
| Patrón deepLink inválido: '<patrón>' <!-- kore-d0077 kore-73f1185e9285 --> | Usar segmentos literales o `{campo}` separados por `/`, sin esquema, host, query ni barra inicial y sin repetir campos. |
| El campo '<campo>' de deepLink no existe en la ruta <!-- kore-d0078 kore-e35b1eb10715 --> | Usar el nombre serial de un campo de la ruta. |
| El campo obligatorio de deepLink necesita un nombre serial válido como marcador <!-- kore-d0079 kore-1accb1f39c3a --> | Usar un nombre serial que se pueda escribir como `{campo}` en el camino. |
| Faltan campos obligatorios en el camino de deepLink: <campos>. Usa deepLink = "<patrón>" <!-- kore-d0080 kore-a8382af73b02 --> | Agregar cada campo sin valor por defecto al camino como `{campo}`. La query admite los campos con valor por defecto. |
| @WithTransition solo se admite en destinos de tipo Screen <!-- kore-d0081 kore-84980f41af7a --> | Aplicar la transición a una pantalla. |
| @InShell y @NoShell no se pueden usar en la misma pantalla <!-- kore-d0082 kore-11cef38ac25f --> | Elegir una de las dos anotaciones. |
| @Guarded necesita una clave de guard accesible declarada como objeto <!-- kore-d0083 kore-3f1b54068c4d --> | Declarar un objeto accesible que implemente `KoreGuardKey`. |
| @Guarded repite la clave `<X>` en la misma pantalla <!-- kore-d0084 kore-88e6ac09fd9e --> | Declarar esa clave una vez. |
| @`<Anotación>` necesita una clave de navegación accesible declarada como objeto <!-- kore-d0085 kore-ceedb63c836e --> | Declarar una clave visible del tipo que requiere la anotación. |
| @KoreGuard requiere una clase que implemente Guard <!-- kore-d0086 kore-76e0ec71c6b5 --> | Implementar `Guard` en una clase que Koin pueda construir. |
| @KoreShell no admite parámetros de contexto <!-- kore-d0087 kore-2fe04c4a07cd --> | Obtener el contexto dentro del composable. |
| @KoreShell requiere una función @Composable de nivel superior con content: @Composable () -> Unit y valores por defecto en los otros parámetros <!-- kore-d0088 kore-6e9867bbab30 --> | Ajustar la firma del composable de la Shell. |
| @KoreTransition requiere un objeto accesible que implemente NavTransition <!-- kore-d0089 kore-2e95a6af6978 --> | Declarar la implementación como objeto visible. |
| La clave de navegación `<X>` tiene más de una implementación: `<implementaciones>` <!-- kore-d0090 kore-c9b32951294c --> | Conservar una implementación por clave y reservar las claves incorporadas. |
| Falta la implementación de la clave de navegación `<X>` <!-- kore-d0091 kore-bd2d7c8a4107 --> | Registrar su implementación e incluir el módulo en la app. |
| La ruta `<R>` se registra más de una vez: `<módulos>` <!-- kore-d0092 kore-1ebe493b71bd --> | Conservar un destino por clase de ruta. |
| El nombre serial de ruta '`<X>`' es ambiguo: `<rutas>` <!-- kore-d0093 kore-183d8deef332 --> | Asignar nombres seriales distintos con `@SerialName`. |
| La @Action `<X>` admite un solo Navigator <!-- kore-d0094 kore-38e3d242f2e3 --> | Declarar un único parámetro `Navigator`. |
| El Navigator de la @Action `<X>` no puede ser anulable <!-- kore-d0095 kore-907860e9acaa --> | Declarar `Navigator` sin `?`. |
| El Navigator de la @Action `<X>` no puede ser vararg <!-- kore-d0096 kore-780c2e7db952 --> | Quitar `vararg`. |
| El Navigator de la @Action `<X>` debe ir después del intent <!-- kore-d0097 kore-8e4b122b5a6e --> | Colocarlo al final de la firma. |
| La @Action `<X>` recibe el intent o nada, con un Navigator opcional al final <!-- kore-d0098 kore-e3e556f367d9 --> | Ajustar la firma de la acción a esos parámetros. |
| El tipo `<T>` de `<argumento>` en la @Action `<X>` debe ser accesible desde el despacho generado <!-- kore-d0099 kore-992c75d82ffe --> | Hacer visible el tipo declarado en `navigatesTo` o `returnsResult`. |
| La ruta `<R>` de navigatesTo en la @Action `<X>` debe ser @Serializable <!-- kore-d0100 kore-15698878694e --> | Anotar la clase de ruta con `@Serializable`. |
| Falta kore-navigation para generar el registro de Shells, transiciones y guards <!-- kore-d0101 kore-6d2f2d9a1152 --> | Agregar `kore-navigation` al módulo. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Falta kore-navigation: @KoreScreen se publica en el spec sin generar destinos. <!-- kore-d0102 kore-77e747d291c8 --> | Agregar `kore-navigation` al módulo para generar destinos. | El módulo declara pantallas y carece del artefacto de navegación. |
| El UiState de la pantalla no es @Serializable: el driver solo publica su forma. <!-- kore-d0103 kore-d31081652538 --> | Anotar el estado con `@Serializable` si se necesitan sus valores en el driver. | El módulo tiene `kore-driver` y la pantalla expuesta usa un estado sin serializer. |

### Intents serializables

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Falta kotlinx-serialization-json en el módulo de `<raíz>`. El despacho por type y JSON queda deshabilitado. <!-- kore-d0104 kore-a67c0a35533b --> | Agregar `kotlinx-serialization-json` al módulo. | La raíz y las variantes concretas son serializables, pero falta la dependencia JSON. |
| La jerarquía de intents `<raíz>` es parcialmente serializable. Falta @Serializable en `<tipos>`. El despacho por type y JSON queda deshabilitado. <!-- kore-d0105 kore-e9ffdbd83266 --> | Anotar la raíz sellada y todas las variantes concretas con `@Serializable`. | Solo una parte de la jerarquía requerida está anotada. |
| El polimorfismo abierto de `<tipo>` no valida las restricciones de `<subclase>` <!-- kore-d0106 kore-dc535be6807b --> | Usar una jerarquía sellada serializable para validar las variantes. | KSP ve una subclase con restricciones en el módulo. |

### Restricciones de campos

| Mensaje | Qué hacer |
|---|---|
| `<campo>`: no se puede resolver el tipo del campo con restricciones <!-- kore-d0107 kore-ff59801c1a0a --> | Corregir el tipo o sus imports. |
| `<campo>`: @`<Min o Max>` requiere un entero con signo <!-- kore-d0108 kore-733093fc57ab --> | Usar `Byte`, `Short`, `Int` o `Long`. |
| `<campo>`: @Min debe ser menor o igual que @Max <!-- kore-d0109 kore-1d006049366b --> | Ordenar los límites. |
| `<campo>`: @`<DecimalMin o DecimalMax>` requiere un Float o Double <!-- kore-d0110 kore-8eb01ffa2555 --> | Usar `Float` o `Double`. |
| `<campo>`: @`<DecimalMin o DecimalMax>` requiere un límite finito <!-- kore-d0111 kore-b11ac9be49e3 --> | Usar un valor finito. |
| `<campo>`: @DecimalMin debe ser menor o igual que @DecimalMax <!-- kore-d0112 kore-e908b12cfa47 --> | Ordenar los límites. |
| `<campo>`: @`<Length, Pattern o NotBlank>` requiere un String <!-- kore-d0113 kore-aeeac4d11d64 --> | Aplicar la anotación a un `String`. |
| `<campo>`: @Size requiere una lista o set <!-- kore-d0114 kore-76667b22fb70 --> | Aplicar la anotación a una lista o un set. |
| `<campo>`: @`<Length o Size>` requiere límites no negativos y min ≤ max <!-- kore-d0115 kore-3427048ba711 --> | Usar límites no negativos y ordenados. |
| `<campo>`: @Pattern requiere @Length(max = …) en el mismo campo; por ejemplo, @Length(max = 100) <!-- kore-d0116 kore-9372fe52b7ad --> | Agregar un máximo explícito. |
| `<campo>`: @Pattern contiene una regex inválida o fuera del subconjunto común de Kotlin Regex y ECMA-262 <!-- kore-d0117 kore-1a7c3f4bd1a1 --> | Corregir la sintaxis y usar el subconjunto admitido. |
| `<campo>`: @Pattern contiene una regex con riesgo de backtracking catastrófico: grupo cuantificado con cuantificadores internos o alternativas que pueden solaparse <!-- kore-d0118 kore-c3cf0b6bf667 --> | Acotar la repetición externa o simplificar el grupo. |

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
| @HttpClientInstance va sobre una función que devuelve HttpClient <!-- kore-d0119 kore-0c0420a2b56f --> | Anotar la función que crea el cliente |
| @HttpClientInstance `<X>` debe ser una función de primer nivel <!-- kore-d0120 kore-cab287abeb82 --> | Moverla fuera de la clase o del objeto |
| @HttpClientInstance `<X>` debe ser pública o internal: la llama el módulo de Koin generado <!-- kore-d0121 kore-6d4dabc6f904 --> | Darle visibilidad pública o interna |
| @HttpClientInstance `<X>` no admite parámetros de contexto <!-- kore-d0122 kore-afee79ce6dd8 --> | Declarar las dependencias como parámetros ordinarios. |
| @HttpClientInstance `<X>` no puede ser de extensión ni genérica <!-- kore-d0123 kore-5d43bbeef829 --> | Quitar el receptor y los parámetros de tipo |
| @HttpClientInstance `<X>` no puede ser suspend: Koin la llama desde un bloque sin suspensión <!-- kore-d0124 kore-3156c408fbdb --> | Crear el cliente desde una función sin suspensión |
| @HttpClientInstance `<X>` debe devolver HttpClient <!-- kore-d0125 kore-ad5f3a1b9375 --> | Devolver el tipo de Ktor sin nulabilidad |
| @HttpClientInstance `<X>` tiene sobrecargas <!-- kore-d0126 kore-3324118ad0ae --> | Darle un nombre único en el paquete |
| El HttpClient por defecto se declara más de una vez: … <!-- kore-d0127 kore-b7af23534bf9 --> | Dar un nombre a los demás clientes |
| El HttpClient con nombre "`<n>`" se declara más de una vez: … <!-- kore-d0128 kore-c53572d4ea69 --> | Cambiar uno de los nombres que enumera el diagnóstico |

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
| @RemoteDS `<X>` necesita kore-networking. Activa networking() en el plugin de Kore <!-- kore-d0129 kore-64ec35cde19e --> | Activar `networking()`. |
| @RemoteDS `<X>` debe llamarse <Base>RemoteDS <!-- kore-d0130 kore-098f592c24eb --> | Dar el sufijo `RemoteDS` a la interfaz. |
| @RemoteDS `<X>` requiere una interfaz pública o internal accesible y sin genéricos <!-- kore-d0131 kore-bf6a165adf74 --> | Declarar una interfaz accesible sin parámetros de tipo. |
| @RemoteDS `<X>` no admite propiedades <!-- kore-d0132 kore-2b536946d401 --> | Declarar operaciones mediante funciones. |
| @RemoteDS `<X>` solo admite client en una interfaz <!-- kore-d0133 kore-939a4610cef2 --> | Quitar `client` de la clase. |
| @RemoteDS `<X>` debe ser suspend <!-- kore-d0134 kore-6dbe2cf14183 --> | Declarar la función con `suspend`. |
| @RemoteDS `<X>` requiere una función accesible, sin receptor, genéricos ni parámetros de contexto <!-- kore-d0135 kore-834f086a8e06 --> | Ajustar la firma del contrato. |
| @RemoteDS `<X>` requiere exactamente una anotación de método HTTP <!-- kore-d0136 kore-0c97c404b704 --> | Elegir un método HTTP. |
| @RemoteDS `<X>` debe devolver NetworkOutput<T> <!-- kore-d0137 kore-d7c00f07e2c9 --> | Usar `NetworkOutput<T>` o `Output<T, NetworkError>`. |
| @RemoteDS `<X>` requiere parámetros con nombre <!-- kore-d0138 kore-76332e406e35 --> | Declarar los nombres de los parámetros. |
| @RemoteDS `<X>` el parámetro `<p>` requiere exactamente una anotación HTTP de parámetro <!-- kore-d0139 kore-368918c07c51 --> | Elegir una entre `@Path`, `@Query`, `@Header`, `@Body` y `@Url`. |
| @RemoteDS `<X>` no puede resolver el tipo de `<p>` <!-- kore-d0140 kore-c78d7a5d9a69 --> | Resolver el tipo del parámetro en el módulo. |
| @RemoteDS `<X>` el parámetro `<p>` no admite vararg <!-- kore-d0141 kore-daad85e86554 --> | Usar un parámetro regular. Para `@Query` se admite un `Iterable`. |
| @RemoteDS `<X>` @Path requiere un parámetro no nulo <!-- kore-d0142 kore-4afa7c4bc64e --> | Quitar la nulabilidad del segmento. |
| @RemoteDS `<X>` @Url requiere un String o Url no nulo <!-- kore-d0143 kore-b528a6ccc621 --> | Usar uno de esos tipos para la URL dinámica. |
| @RemoteDS `<X>` @Header tiene un nombre inválido: `<nombre>` <!-- kore-d0144 kore-a6821001521b --> | Usar un nombre de cabecera HTTP válido. |
| @RemoteDS `<X>` admite un solo @Url <!-- kore-d0145 kore-fff2b30cc3b6 --> | Conservar un parámetro de URL dinámica. |
| @RemoteDS `<X>` @Url requiere una ruta vacía <!-- kore-d0146 kore-c653be1356ff --> | Omitir la ruta del método HTTP. |
| @RemoteDS `<X>` una ruta vacía requiere @Url <!-- kore-d0147 kore-2d122ba6b07b --> | Declarar una ruta relativa o una URL dinámica. |
| @RemoteDS `<X>` requiere una ruta relativa a la URL base, sin / inicial <!-- kore-d0148 kore-2f3d5223d83b --> | Usar una ruta como `notes/{id}`. |
| @RemoteDS `<X>` requiere una ruta HTTP relativa con marcadores {nombre} <!-- kore-d0149 kore-f59edc42c6dd --> | Mover la URL completa a `@Url` y los parámetros de consulta a `@Query`. |
| @RemoteDS `<X>` repite un nombre de @Path <!-- kore-d0150 kore-a81c981257a0 --> | Usar un parámetro por marcador. |
| @RemoteDS `<X>` tiene marcadores sin @Path: … <!-- kore-d0151 kore-e2725be6ebce --> | Añadir el parámetro que reemplaza cada marcador. |
| @RemoteDS `<X>` tiene @Path sin marcador: … <!-- kore-d0152 kore-c5d6b98e50bc --> | Añadir los marcadores a la ruta o ajustar los parámetros. |
| @RemoteDS `<X>` admite un solo @Body <!-- kore-d0153 kore-342b6bd89355 --> | Agrupar los campos del cuerpo en un DTO. |
| @RemoteDS `<X>` @Get no admite @Body <!-- kore-d0154 kore-073fa3bffd18 --> | Usar parámetros de consulta o un método que admita cuerpo. |
| @RemoteDS `<X>` @Delete no admite @Body <!-- kore-d0155 kore-e33d66f1145b --> | Usar parámetros de ruta o un método que admita cuerpo. |
| @RemoteDS `<X>` tiene un @Headers mal formado: `<cabecera>`. Usa "Nombre: valor" <!-- kore-d0156 kore-322d2717d833 --> | Ajustar el formato y el nombre de la cabecera fija. |
| @RemoteDS `<X>` requiere un @Body serializable. Declara @DtoMapper fun … con retorno serializable <!-- kore-d0157 kore-3dcf495adf32 --> | Usar un tipo serializable o convertir el cuerpo con un mapper. |
| @RemoteDS `<X>` requiere una respuesta serializable. Declara @DtoMapper fun … con receptor serializable <!-- kore-d0158 kore-767201505445 --> | Usar un tipo serializable o convertir la respuesta con un mapper. |
| @RemoteDS `<X>` tiene un @DtoMapper de respuesta ambiguo: … <!-- kore-d0159 kore-fa537b70882e --> | Conservar un mapper para ese retorno exacto. |
| @RemoteDS `<X>` tiene un @DtoMapper de cuerpo ambiguo: … <!-- kore-d0160 kore-90da08d3bde1 --> | Conservar un mapper para ese receptor exacto. |
| @RemoteDS `<X>` pide el HttpClient por defecto (de `<id>`), pero ni la app ni sus features lo declaran con @HttpClientInstance <!-- kore-d0161 kore-97008e46c40c --> | Registrar el cliente por defecto o seleccionar un cliente con nombre. |
| @RemoteDS `<X>` pide el HttpClient con nombre "`<n>`" (de `<id>`), pero ni la app ni sus features lo declaran con @HttpClientInstance <!-- kore-d0162 kore-07f4f36b2f07 --> | Registrar el cliente solicitado en un módulo que cargue la app. |

### Mappers DTO

| Mensaje | Qué hacer |
|---|---|
| @DtoMapper `<X>` debe ser una extensión de primer nivel pública o internal, sin parámetros, genéricos ni suspend <!-- kore-d0163 kore-189a48a650e3 --> | Ajustar la función a la firma de mapper. |
| @DtoMapper `<X>` requiere tipos de receptor y retorno resueltos <!-- kore-d0164 kore-dfeb7cfb6603 --> | Resolver ambos tipos en el módulo. |
| @DtoMapper `<X>` debe llamarse `<nombre>` <!-- kore-d0165 kore-3654aaa3768c --> | Usar `to` seguido del nombre simple del retorno. |

### Casos de uso

| Mensaje | Qué hacer |
|---|---|
| @UseCase `<X>` debe llamarse <Base>UC <!-- kore-d0166 kore-e7c78b507995 --> | Darle una base y el sufijo `UC` |
| @UseCase `<X>` debe declarar una sola función pública operator fun invoke <!-- kore-d0167 kore-87484714bea1 --> | Declarar un solo `invoke` público y operador |
| @UseCase `<X>` debe declarar como private el miembro `<miembro>` <!-- kore-d0168 kore-d45bd1cd7d53 --> | Hacer privado el miembro o moverlo fuera del caso de uso |
| @UseCase `<X>` admite a lo sumo un parámetro de invoke de una clase del mismo paquete <!-- kore-d0169 kore-89300601f702 --> | Agrupar los datos propios en un parámetro |
| @UseCase `<X>`: la clase de parámetros `<tipo>` debe llamarse `<nombre esperado>` <!-- kore-d0170 kore-38b08ee3cba8 --> | Usar `<Base>Params` para la clase del mismo paquete |
| @UseCase `<X>`: la clase de resultado `<tipo>` debe llamarse `<nombre esperado>` <!-- kore-d0171 kore-2f7bf866f030 --> | Usar `<Base>Result` también dentro de envoltorios como `Result` |

### Repositorios

| Mensaje | Qué hacer |
|---|---|
| @Repository `<X>` debe llamarse <Base>RepositoryImpl <!-- kore-d0172 kore-f7907b2bf021 --> | Darle una base y el sufijo `RepositoryImpl` |
| @Repository `<X>` debe implementar directamente una única interfaz `<nombre esperado>` <!-- kore-d0173 kore-3b62a2e6f8b9 --> | Implementar directamente una interfaz con el nombre de la clase sin `Impl` |
| @Concurrent `<X>` va en una implementación @Repository <!-- kore-d0174 kore-9950c934dd51 --> | Mover la anotación a la implementación del repositorio o su función. |
| @QueueKey `<X>` va en una implementación @Repository <!-- kore-d0175 kore-0d073359fb4b --> | Aplicar la anotación a un parámetro de una sobrescritura del repositorio. |
| @SharedQueue `<X>` va en una implementación @Repository <!-- kore-d0176 kore-af0c1cb2e4cc --> | Aplicar la anotación a una sobrescritura del repositorio. |
| @Concurrent `<X>` debe sobrescribir una función de `<repositorio>` <!-- kore-d0177 kore-0cf2250f333d --> | Aplicar la anotación a una sobrescritura del contrato. |
| @QueueKey `<X>` debe sobrescribir una función de `<repositorio>` <!-- kore-d0178 kore-81081afa0456 --> | Aplicar la anotación a una sobrescritura del contrato. |
| @SharedQueue `<X>` debe sobrescribir una función de `<repositorio>` <!-- kore-d0179 kore-4484f6372c8e --> | Aplicar la anotación a una sobrescritura del contrato. |
| @Concurrent `<X>` sobra: la función ya pasa directo <!-- kore-d0180 kore-87c66c4b8f7f --> | Quitar la anotación redundante. |
| @QueueKey `<X>` requiere una función en cola <!-- kore-d0181 kore-483b98b7a9d2 --> | Usar la anotación en un parámetro de una función en cola. |
| @SharedQueue `<X>` requiere una función en cola <!-- kore-d0182 kore-34e41b5cc0b6 --> | Usar la anotación en una función en cola. |
| @QueueKey `<X>`(`<p>`) requiere un tipo con igualdad estructural <!-- kore-d0183 kore-590c50b134ea --> | Usar un tipo admitido y conservar su igualdad y hash durante la llamada. |
| @SharedQueue `<X>` necesita una clase marcadora con nombre calificado <!-- kore-d0184 kore-7f2222cdf0cf --> | Declarar un tipo marcador con nombre calificado. |
| @SharedQueue `<X>`: las funciones con `<marcador>` comparten cola solo si usan los mismos @QueueKey (cantidad y tipos en el mismo orden) o ninguno <!-- kore-d0185 kore-1da93e41b575 --> | Alinear la cantidad y los tipos de las claves en orden. |
| @Repository `<X>` necesita kore-sync: aplica el plugin de Kore o agrega kore-sync al classpath. @Concurrent saca la función de la cola <!-- kore-d0186 kore-ebe5a1352d4a --> | Aplicar el plugin o agregar el artefacto al classpath. |
| @Repository `<X>` tiene una firma que Kore no puede reproducir: marca la función con @Concurrent <!-- kore-d0187 kore-5bf79ce20b95 --> | Marcar la función con `@Concurrent`. |
| @Repository `<X>` no puede generar `<tipo>`: … <!-- kore-d0188 kore-18d4655d5656 --> | Resolver el conflicto con el nombre del envoltorio generado. |

### Fuentes de datos

El módulo que registra una fuente de datos necesita un id. La anotación propia con `@DataSource` puede declararse en un módulo aparte sin id.

| Mensaje | Qué hacer |
|---|---|
| La anotación @DataSource `<X>` debe terminar en DS <!-- kore-d0189 kore-d47518fb6326 --> | Darle a la anotación el sufijo `DS` |
| `<X>` lleva más de una anotación de fuente de datos: `<anotaciones>` <!-- kore-d0190 kore-a13ff455d59d --> | Dejar una |
| La fuente de datos `<X>` debe terminar en `<sufijo>` <!-- kore-d0191 kore-e1261437302b --> | Terminar el nombre de la clase con el nombre de la anotación |

### Calificadores de Koin

| Mensaje | Qué hacer |
|---|---|
| @Single: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre <!-- kore-d0192 kore-2fc1e9b32c04 --> | Omitir `name` o indicar un nombre con al menos un carácter distinto de un espacio. |
| @Factory: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre <!-- kore-d0193 kore-0a59e68c6af2 --> | Omitir `name` o indicar un nombre con al menos un carácter distinto de un espacio. |
| @HttpClientInstance: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre <!-- kore-d0194 kore-eb20cd82e2da --> | Omitir `name` para el cliente por defecto o indicar un nombre válido. |
| @Named: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre <!-- kore-d0195 kore-02781de5c618 --> | Quitar `@Named` para pedir la dependencia sin nombre o indicar el nombre del registro. |

### `@Single` y `@Factory`

En estas tablas, `<registro>` representa la anotación seguida por el nombre de la declaración
(por ejemplo, `@Single ejemplo.Cliente`).

| Mensaje | Qué hacer |
|---|---|
| `<registro>`: `<tipo>` en binds debe ser un supertipo de la clase <!-- kore-d0196 kore-4d748a4fc130 --> | Dejar solo supertipos de la clase en `binds` |
| `<registro>` debe ser una función de primer nivel <!-- kore-d0197 kore-088a2f070806 --> | Moverla al primer nivel del archivo |
| `<registro>` debe ser pública o internal: la llama el módulo de Koin generado <!-- kore-d0198 kore-74ca938bdc1a --> | Quitar `private` |
| @Single `<X>` no admite parámetros de contexto <!-- kore-d0199 kore-987c8cca9380 --> | Declarar las dependencias como parámetros ordinarios. |
| @Factory `<X>` no admite parámetros de contexto <!-- kore-d0200 kore-99bfc9b5b885 --> | Declarar las dependencias como parámetros ordinarios. |
| `<registro>` no puede ser de extensión ni genérica <!-- kore-d0201 kore-0f4e0cdddb56 --> | Usar una función común sin parámetros de tipo |
| `<registro>` no puede ser suspend: Koin la llama desde un bloque sin suspensión <!-- kore-d0202 kore-42fc97418e08 --> | Quitar `suspend` y hacer el trabajo suspendido después de crear la dependencia |
| `<registro>` no admite binds en una función <!-- kore-d0203 kore-70340ad92df5 --> | Quitar `binds` y devolver el tipo que se quiere registrar |
| `<registro>` debe devolver un tipo resuelto, no nulo y distinto de Unit y Nothing <!-- kore-d0204 kore-96a4b26d698c --> | Corregir el tipo de retorno |
| `<registro>` tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre <!-- kore-d0205 kore-b56860448048 --> | Darle un nombre propio en el paquete |

### Clases que Kore crea por constructor

Estos mensajes valen para las clases con `@UseCase`, `@Repository`, una anotación de fuente de datos,
`@Single` o `@Factory`.

| Mensaje | Qué hacer |
|---|---|
| `<registro>` debe ser una clase concreta <!-- kore-d0206 kore-97d24e4a227b --> | Declarar una clase que se pueda instanciar |
| `<registro>` no puede ser genérica ni inner: Koin la crea con su constructor <!-- kore-d0207 kore-e6f9355008fa --> | Quitar los parámetros de tipo o mover la clase fuera de la instancia que la contiene |
| `<registro>` debe ser pública o internal: la crea el módulo de Koin generado <!-- kore-d0208 kore-8606ce0d90f2 --> | Hacer visibles la clase y las declaraciones que la contienen |
| `<registro>` necesita un constructor primario: con él lo crea Koin <!-- kore-d0209 kore-5d8a6f50936f --> | Declarar un constructor primario |
| El constructor de `<registro>` debe ser público o internal: lo llama el módulo de Koin generado <!-- kore-d0210 kore-7a9bfa5f0188 --> | Darle visibilidad pública o `internal` |

### Conflictos y duplicados

Kore compara la clase registrada, sin argumentos de tipo, y su qualifier dentro de cada módulo Gradle. Incluye
las interfaces de repositorio y de fuentes remotas, los ViewModels, las clases de casos de uso y de fuentes, las definiciones
sin capa con sus `binds` y retornos, y los clientes HTTP. Al compilar la app, Kore también
comprueba los duplicados entre módulos para `@HttpClientInstance`. Los clientes
`HttpClient` que la app registra con `@Single` o `@Factory` se comprueban solo dentro del módulo que los declara,
igual que los demás registros generales.

| Mensaje | Qué hacer |
|---|---|
| `<X>` lleva más de una anotación de registro de Kore: `<anotaciones>` <!-- kore-d0211 kore-a4cf7d6dab86 --> | Dejar una anotación de registro |
| `<X>` tiene `<anotaciones>` de Kore y @Single de Koin Annotations: quedaría registrada dos veces en Koin <!-- kore-d0212 kore-bf93a0af4b89 --> | Quitar el @Single de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @Factory de Koin Annotations: quedaría registrada dos veces en Koin <!-- kore-d0213 kore-9482a4754a17 --> | Quitar el @Factory de Koin Annotations |
| `<X>` tiene `<anotaciones>` de Kore y @KoinViewModel de Koin Annotations: quedaría registrada dos veces en Koin <!-- kore-d0214 kore-4091965914b1 --> | Quitar @KoinViewModel. Con @KoreModel se usa el mensaje de la tabla de ViewModels |
| `<X>` y `<otras declaraciones>` registran `<tipo>` (`<qualifier>`) en Koin: quedaría solo una <!-- kore-d0215 kore-ae7e01267f12 --> | Dejar un solo registro o distinguirlos con nombres donde la anotación lo permita |

`<qualifier>` vale `sin name` o `con name = "<nombre>"`. Las anotaciones `@Single` y `@Factory` de Koin
Annotations se identifican por su nombre calificado en `org.koin.core.annotation`.
