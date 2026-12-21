# El procesador

[English](processor.md)

`kore-compiler` es el procesador de símbolos de Kore para KSP2. Lee las anotaciones del módulo de
Gradle, comprueba que cumplan las reglas y genera el código que despacha intents y registra las
dependencias en Koin. También genera pistas para que otros módulos descubran esos registros.
Aquí encontrarás los archivos que genera, sus nombres y los errores de compilación. Consulta
[el README](../README.es.md#usarlo) para configurar Gradle y [la guía](guide.es.md) para aprender
a usar cada anotación.

## Cómo corre

- **Fuentes principales.** En un módulo multiplataforma, KSP procesa `commonMain`
  (`kspCommonMainMetadata`). Todas las plataformas comparten el código que genera. En módulos JVM,
  como los del [ejemplo de escritorio](../samples/desktop/README.es.md), procesa las fuentes
  principales (`ksp`). En apps Android con Kotlin integrado, KSP se ejecuta por cada variante de
  AGP y escribe los archivos en `build/generated/ksp/<variant>/kotlin`.
- **Primera ronda de KSP.** El procesador lee las fuentes del módulo y las declaraciones compiladas
  de sus dependencias. Omite las rondas siguientes.
- **Errores.** Kore puede informar varios errores en una misma etapa y señala el símbolo correspondiente
  cuando lo conoce. Si la validación falla, el procesador se detiene sin generar archivos y falla la tarea
  de KSP. Al corregir esos errores, puedes encontrar otros en las etapas siguientes.

## Opciones de KSP

El complemento `com.keltam.kore` configura estas opciones. Si configuras KSP a mano, usa `ksp { arg("key", "value") }`.

| Opción | Qué hace | Valor con el complemento |
|---|---|---|
| `kore.moduleId` | ID único del módulo. Si lo omites, KSP usa el nombre calificado del punto de entrada o, en una app sin `@Kore`, `kore.package`. | Ruta del proyecto Gradle, como `:feature:notes`. |
| `kore.app` | `true` activa la generación y validación de app. `false` impide declarar una entrada `@Kore`. | Pasa `true` para la capa `App` (`app()`) o, sin capa, con `application` o `com.android.application`. Pasa `false` para cualquier otra capa declarada o inferida. Lo omite en módulos sin capa que no son apps. |
| `kore.start` | Acepta `true` o `false`. En apps sin `@Kore`, KSP incluye por defecto las dos sobrecargas de `startKore` en `KoreModules.kt`. Con `false` omite esas funciones. | `false` en apps, donde las genera el complemento. En features se omite. |
| `kore.package` | Paquete para `KoreStart.kt` del complemento y para `koreModules` en apps. KSP lo exige en apps sin `@Kore`. El complemento necesita un paquete para generar el arranque. Kore siempre escribe las pistas en `com.keltam.kore.generated`. | `packageName`, `namespace` de Android o `group` de Gradle, en ese orden. |
| `kore.exclude` | Identificadores de los módulos que quieres excluir del descubrimiento en una feature o app, separados por comas. | Los identificadores de `exclude(…)`. |
| `kore.layer` | Capa del proyecto. `ui` y `app` activan reglas de uso del tema, y `design` activa reglas de declaración. | Nombre de la capa en minúsculas. |
| `kore.design` | Habilita las reglas del [sistema de diseño](guide.es.md#el-design-system). | `true` si el proyecto incluye un módulo `design`. |
| `kore.designCheck` | Gravedad de los diagnósticos del sistema de diseño. | `strict`, `warn` u `off`. Por defecto, `strict`. |

Si el proyecto tiene un módulo de diseño y `designCheck` vale `strict` o `warn`, el complemento
pasa `kore.buildDir` para excluir el directorio de compilación de las comprobaciones de diseño en
`ui`, `app` y `design`. También desactiva el procesamiento incremental de KSP en esos módulos para
poder revisar las declaraciones y los imports de otros archivos. En esas mismas condiciones, si
el lanzador de Android delega el arranque en un módulo compartido, el complemento configura
`kore.designOnly=true` para que KSP solo revise el diseño en el lanzador. Siempre que se ejecuta,
el procesador comprueba la firma de `@KoreTheme` sin importar el valor de `designCheck`.

## Lo que genera

Declara la función con `@KoreScreen` como `<X>Screen`, también para diálogos y hojas inferiores.
Usa `Stateful<XViewModel> { … }` dentro de la función y omite el parámetro del ViewModel. KSP busca
una clase `<X>ViewModel` con `@KoreModel` en el mismo paquete. Si está en otro módulo del
classpath, debe ser pública. Su nombre calificado aparece en `screens[].viewModel`.
Si la función de pantalla recibe otros parámetros, dales valores por defecto.

KSP copia la descripción de `@Description` de la clase de ruta en `screens[].description` y en
el `inputSchema` del destino. Para `viewModels[].description`, ordena por nombre calificado las
rutas del mismo módulo que usan ese ViewModel y elige la primera descripción no vacía. Si la ruta
no tiene descripción, `screens[].description` vale `""`. Si ninguna ruta del módulo aporta una,
`viewModels[].description` también vale `""`.

En cada variante concreta de un intent, `@Description` aporta el texto de `intents[].description`
y de su `inputSchema`. Usa la misma anotación en las propiedades para describir cada campo.

Cada archivo que genera el procesador empieza con `// Generated by Kore (kore-compiler). Do not edit.`

| Archivo | Qué declara | Paquete y visibilidad |
|---|---|---|
| `NotesViewModelDispatch.kt`, uno por `@KoreModel` | `suspend fun dispatchNotesViewModelIntent(viewModel, intent)` usa un `when` para llamar a la `@Action` de cada intent. Si no hay variantes de intent, la función no hace nada. | En el paquete del ViewModel, `internal`. Lo usan el registro y `bindKoreIntents` en las pruebas. |
| `KoreModule_<id>.kt`, uno por módulo, incluida la app | Un `object KoreModule_<id>` con `@KoreModuleHint` y `val module: Module` | Público, en `com.keltam.kore.generated`. |
| `KoreModules.kt` en apps sin `@Kore` o cuando el complemento genera el arranque | `val koreModules: List<Module>` empieza por el módulo de la app. Luego vienen los módulos que Kore descubre, en orden de ID. Si indicas los módulos en `@Kore`, Kore respeta el orden de la lista. Si configuras KSP a mano sin `@Kore` y omites `kore.start` o lo defines como `true`, también declara las dos sobrecargas de `startKore`. | En `kore.package`. Es público salvo cuando el complemento también genera el arranque para una entrada `@Kore`, en cuyo caso es `internal`. |

En `com.keltam.kore.generated`, KSP también escribe `KoreSpec_<id>.kt` y, si el módulo cuenta
con `kore-navigation` y declara pantallas o implementaciones de navegación, `KoreDestinations_<id>.kt`.

El complemento genera `KoreStart.kt` por separado. Llama a `KoreStartKt.startKore()` desde Java
o desde Swift si importas un framework Kotlin/Native mediante Objective-C. Si configuras KSP a mano
sin `@Kore` y omites `kore.start` o usas `true`, llama a `KoreModulesKt.startKore()`. Con un punto de
entrada anotado, KSP genera las extensiones de Koin en `<Entrada>Koin.kt`. Para acceder a los
registros desde el punto de entrada, usa `koinModules` con `@Kore` y `koinModule` con `@KoreModule`.
Con `@KoreModule`, KSP también genera una clase con `@KoreManifest` en `<Entrada>Manifest.kt`.

`startKore { … }` aplica la configuración de Koin (logger, `allowOverride`, `androidContext` y propiedades)
antes de cargar `koreModules`. Los módulos adicionales del bloque también se cargan primero. Si un módulo
adicional y Kore registran la misma clave, gana la definición de Kore con la política predeterminada y el
arranque falla con `allowOverride(false)`. Para reemplazar una definición de Kore, llama a
`loadKoinModules(…)` después de `startKore()` o arranca manualmente con `startKoin` y carga el reemplazo al final.

Kore genera una sobrecarga sin argumentos porque Swift no recibe los valores por defecto de Kotlin.

Para formar el nombre de la pista, Kore conserva las letras y los dígitos ASCII del ID. Convierte
`_` en `__`, `:` en `_c` y cada unidad UTF-16 restante en `_x` seguido de cuatro dígitos hexadecimales.
Por ejemplo, `:feature:notes` da lugar a `KoreModule__cfeature_cnotes`. Si el módulo no tiene
declaraciones de Kore, ID ni marca de app, el procesador no genera archivos.

Kore registra las dependencias en Koin en el siguiente orden.

- **Clientes HTTP.** Para cada `@HttpClientInstance`, Kore genera
  `single<HttpClient> { provider(param = get(), …) }`. Si el cliente tiene nombre, agrega
  `named("…")`. Al cerrar Koin, el registro llama a `close()` en el cliente.
- **`@Single`, `@Factory` y guards.** Kore registra una sola instancia por implementación de
  `@KoreGuard`. Para las clases con `@Single` o `@Factory`, genera `single { Example(…) }` o
  `factory { Example(…) }`. Para las funciones, especifica el tipo de retorno, como en
  `single<HttpClient> { httpClient(engine = get()) }`. Si el registro tiene nombre, incluye
  el calificador, como en `factory<Formatter>(named("iso")) { isoFormatter() }`.
- **Fuentes de datos.** Para una clase, Kore genera una fábrica como `factory { NotesRemoteDS(api = get()) }`.
  Para una interfaz con `@RemoteDS`, genera la implementación HTTP y registra una fábrica para la interfaz.
- **Repositorios.** Si la clase con `@Repository` tiene funciones en cola, Kore genera
  `factory<NotesRepository> { NotesRepositoryQueued(NotesRepositoryImpl(remote = get()), get()) }`.
  Si ninguna necesita la cola, la fábrica devuelve `NotesRepositoryImpl(remote = get())`.
- **Casos de uso.** Para cada `@UseCase`, Kore genera una fábrica como `factory { AddNoteUC(repository = get()) }`.
- **ViewModels.** Para cada `@KoreModel`, Kore conecta el despacho de intents al crear la instancia
  con `viewModel { ViewModel(param = get(), …).also { it.bindKoreIntents { … } } }`.
  Si el módulo incluye `kore-driver`, KSP agrega un codificador JSON para cada `UiState` con
  `@Serializable`. Para los efectos compatibles, usa el serializador de la variante concreta
  e incluye los valores por defecto sin agregar un discriminador.
- **Navegación.** Si la app incluye `kore-navigation`, Kore registra los destinos.
- **Driver.** Si la app también incluye `kore-driver`, KSP registra el driver en el módulo de la
  app que carga `koreModules`. Registra una instancia única de `KoreNavigation` que comparte con
  el ámbito exterior de la interfaz. Koin crea `KoreDriver` con esa instancia, `koreSpec` y la
  política opcional `KoreDriverPolicy`. El driver publica los valores del estado en `KoreDriverState.Encoded`.
  Si falta el codificador, `Unavailable` conserva la estructura que describe la especificación.

Kore ordena los clientes HTTP por nombre y coloca primero el cliente por defecto. En los demás grupos,
ordena los registros por el nombre calificado de la clase o función que crea la dependencia.

Si una clase declara varios supertipos en `binds`, Kore usa `bind Type::class` para el último.
Para los anteriores usa `.also { it bind Type::class }`. Así conserva el tipo original de la
definición para el siguiente enlace.

```kotlin
single { SystemClock() }.also { it bind Clock::class } bind TimeSource::class
```

Kore usa argumentos nombrados al llamar a constructores y funciones de registro. Para los parámetros
que no admiten `null` genera `get()` y para los que sí lo admiten, `getOrNull()`. Con
`@Named(value = "x")`, genera `get(named("x"))` o `getOrNull(named("x"))`. Kore busca la primera
anotación cuyo nombre corto sea `Named`. Lee el argumento `value` o, si falta, el primero disponible,
y lo usa si es una cadena. Valida el nombre incluso en los parámetros con valor por defecto, pero
omite esos parámetros al generar la llamada. Como Kore llama a las funciones de registro por su
nombre, estas no pueden tener otras sobrecargas de nivel superior en el mismo paquete. Esto incluye
las sobrecargas que KSP encuentra en las dependencias.

En `@Single`, `@Factory`, `@HttpClientInstance` y `@Named`, la cadena vacía (`""`) indica que el registro
no tiene calificador. Kore rechaza los nombres formados solo por espacios y conserva los demás sin recortarlos.

El código generado declara el opt-in a `KoreInternalApi` para usar `KoreModuleHint`, `KoreManifest`,
`KoreIntentDecoder`, `koreGraphSpec` y `koreAppSpec`. El complemento hace lo mismo para `startKoreMcp`.
El archivo de registro declara `@file:OptIn(KoreInternalApi::class)`. Si hay más de 50 definiciones,
Kore las divide en grupos de hasta 50 y genera un `module { }` para cada grupo. El módulo principal
los incluye con `includes(…)` para no superar el límite de tamaño de los métodos de la JVM.

### Encoders de efectos

Para que KSP genere un codificador de efectos con `kore-driver`, anota la raíz y todas las hojas
con `@Serializable`. Ninguna puede tener parámetros de tipo. El módulo del ViewModel debe poder
acceder a esos tipos y a las declaraciones que los contienen. Si una sola variante incumple algún
requisito, Kore omite el codificador de toda la jerarquía (`NoEncoder`) y la herramienta solo muestra
`type`. La tabla supone que se cumplen los demás requisitos.

| Forma del efecto | ¿Encoder? | Diagnóstico |
|---|---|---|
| Clase final o `data class` | Sí | — |
| `object` o `data object` | Sí | — |
| Raíz sellada con variantes `data class` y `data object` | Sí | — |
| Tipos sellados anidados con hojas finales | Sí | — |
| Hoja y contenedor `internal` del mismo módulo | Sí | — |
| Raíz y hojas públicas de una dependencia | Sí | — |
| Raíz u hoja genérica | No | `kore-d0217` |
| Hoja `private` anidada o de nivel superior | No | `kore-d0217` |
| Hoja dentro de una clase privada | No | `kore-d0217` |
| Hoja o contenedor `internal` de una dependencia | No | `kore-d0217` |
| Raíz `open` o `abstract` | No | `kore-d0217` |
| Hoja `open` o `abstract` de una jerarquía sellada | No | `kore-d0217` |
| Raíz sin `@Serializable` | No | `kore-d0216` |
| Raíz serializable con una hoja sin anotar | No | `kore-d0216` |
| `UiEffect`, `Nothing` o jerarquía sellada vacía | No | — |

### Las pistas y la validación entre módulos

KSP busca objetos con `@KoreModuleHint` en el paquete `com.keltam.kore.generated` de las dependencias
del classpath de compilación. El módulo que genera KSP incluye sus módulos de Koin con `includes(…)`
en orden de ID. Si indicas los módulos en `@Kore`, Kore usa esa lista y omite el descubrimiento
automático. En ese caso, `kore.exclude` no afecta a la lista.

Cada objeto conserva la misma instancia de `Module` aunque Koin llegue a ella por dos rutas.

- `id` identifica el módulo e `includes` enumera los ID incluidos directa e indirectamente.
- `httpClients` contiene los nombres declarados con `@HttpClientInstance`, con `""` para el cliente por defecto.
  `httpClientsBy` conserva los ID de origen en el mismo orden.
- `remoteClients` enumera los clientes HTTP que piden las interfaces remotas, con `""` para el cliente por defecto.
  `remoteClientsBy` conserva el nombre calificado de cada interfaz en el mismo orden.
  `remoteClientModules` enumera sus ID de origen en el mismo orden que `remoteClientsBy`.

Al compilar la app, Kore comprueba que cada interfaz remota tenga un cliente entre los módulos
que carga la app, incluidas las dependencias indirectas. Solo admite un cliente por nombre y uno
por defecto. Si varias pistas contienen el mismo registro, Kore lo identifica por sus datos y su
origen para contarlo una sola vez. Si la app incluye explícitamente una feature sin pista, Kore
lee en su `@HttpClientManifest` los clientes que ofrece y los que necesitan sus interfaces remotas.

Kore omite los módulos excluidos al validar los clientes. Como sus pistas siguen en el classpath,
sí las tiene en cuenta al buscar conflictos de ID y de clases.

Con `kore.mcp=true`, el complemento agrega `kore-driver` a las dependencias de la app, de los
módulos de presentación (`ui`) y de los módulos sin capa en JVM y KMP. En una app Android con
Kotlin integrado, lo agrega a las variantes depurables cuyo tipo de compilación sea distinto de `release`.

KSP genera los codificadores en el módulo que declara el ViewModel. Si el módulo de la pantalla
incluye `kore-driver` y la pantalla tiene habilitado el driver (`driver = true` por defecto), KSP
comprueba de dónde viene el ViewModel. Si viene de una dependencia compilada, KSP avisa de que
esa dependencia también necesita `kore-driver`.
Inclúyelo en el módulo del ViewModel para publicar los valores del estado.
Con `kore-navigation` y `kore-driver` en la app, KSP registra `KoreNavigation` y
`KoreDriver` en Koin. El puente usa ese driver y el ámbito de navegación de la app. Si tienes
un lanzador Android separado, al arrancar en modo de depuración obtiene el driver de la instancia
de Koin que inicializa el módulo compartido.

### Las colas de los repositorios

Anota la implementación con `@Repository` y obtén la interfaz desde Koin. Kore pone en cola las
llamadas a las funciones `suspend` de la interfaz, incluidas las heredadas. Si llamas directamente
a la implementación, la llamada no pasa por la cola. Las funciones sin `suspend` y las que devuelven `Flow` o
un subtipo como `StateFlow` o `SharedFlow` se ejecutan sin pasar por la cola y sin generar avisos.
Si una función que iría a la cola es una extensión miembro, tiene parámetros de contexto o usa
tipos `T & Any` en su firma, márcala con `@Concurrent`. Kore no puede generar el código que la envuelve.

Si hay funciones en cola, Kore genera una clase `internal` como `NotesRepositoryQueued` en el paquete
de la implementación. Esta clase sobrescribe las funciones en cola y delega el resto en la implementación.
El módulo que genera Kore incluye `koreSyncModule`. Como Koin carga cada módulo una sola vez, los repositorios
de un mismo contenedor de Koin comparten una instancia de `CallQueues`.

Por defecto, cada función tiene su propia cola. La clave incluye el nombre calificado de la interfaz, el nombre de
la función y los tipos de los parámetros, como `com.example.notes.NotesRepository#save(kotlin.String)`.
Las claves de las funciones genéricas incluyen sus cotas para distinguir sobrecargas.
Usa las anotaciones de `com.keltam.kore.sync` en la clase con `@Repository`.

- `@Concurrent` en una función que sobrescribes evita que la llamada pase por la cola. En la clase
  se aplica a todas sus funciones. Omite la anotación en las funciones que ya evitan la cola, porque
  Kore rechaza los usos redundantes.
- `@QueueKey` en un parámetro añade su valor a la clave. Con varios parámetros anotados, la clave es
  `listOf(base, value1, value2, …)` en el orden de la firma. Se aceptan primitivos, `String`, enums, clases
  `data` y `value`, y `data object`, también si admiten `null`. Mantén estables la igualdad estructural y el código hash
  durante la espera y la ejecución.
- `@SharedQueue(marker = Mutations::class)` usa una base como `shared:com.example.notes.Mutations`, común a las
  funciones que nombran la misma clase marcadora, incluso en otros repositorios. En una misma
  compilación, todas deben usar la misma cantidad y los mismos tipos de parámetros `@QueueKey`
  en el mismo orden, o ninguna clave.

El complemento agrega `kore-sync` a los módulos en los que configura el registro de dependencias,
incluidos los módulos sin capa y las apps de un solo módulo. Si una llamada en cola espera el resultado
de otra llamada en la misma cola, ninguna de las dos puede terminar. Usa `@Concurrent` para las
operaciones que deban ejecutarse fuera de la cola.

## Errores

El procesador antepone `[Kore]` a cada mensaje. Cuando hay un símbolo asociado, el mensaje apunta a ese símbolo.
En las tablas, `<X>` y los demás valores entre ángulos representan datos que agrega el procesador.

### Estilo de Kotlin

El compilador y el complemento de Gradle emiten estos diagnósticos. Consulta [cómo corregir los argumentos con E3](style.es.md#migrar-argumentos-con-e3).

| Mensaje | Qué hacer |
|---|---|
| E3: name the argument: `<name> = …` <!-- kore-d0001 kore-d6f98a595e27 --> | Escribe el nombre del parámetro o ejecuta `koreNameArguments` y luego `spotlessApply`. |
| The koreNameArguments migration requires Kotlin 2.5.x. Current version: <version>. <!-- kore-d0002 kore-ff4875945af7 --> | Ejecuta `koreNameArguments` con Kotlin 2.5.x. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| E3 disabled: requires Kotlin 2.5.x, but the project uses <version>. <!-- kore-d0003 kore-6cf9421c2027 --> | Usa Kotlin 2.5.x para activar E3 o silencia el aviso con `kore { namedArguments = false }`. | Una vez por compilación si algún módulo tiene E3 activo con una versión incompatible de Kotlin, incluida la que integra AGP. |

### Mocks

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Mokkery disabled: requires Kotlin 2.5.x, but the project uses <version>. <!-- kore-d0004 kore-38f30eb12d37 --> | Usa Kotlin 2.5.x o desactiva los mocks con `kore { mocks = false }`. | Una vez por compilación si algún módulo tiene los mocks activos con una versión incompatible de Kotlin. |

### Opciones y descubrimiento

Cada módulo de Gradle admite como máximo un punto de entrada anotado. Usa una clase concreta,
sin parámetros de tipo, que Kore pueda instanciar sin argumentos. En una feature, la clase con
`@KoreModule` debe ser pública. En la app, la clase con `@Kore` puede ser pública o `internal`.
Si indicas los módulos en `@Kore`, incluye cada feature una sola vez y omite la propia app.

| Mensaje | Qué hacer |
|---|---|
| kore.app=false does not allow an @Kore entry point <!-- kore-d0005 kore-fd3bc8e07c96 --> | Declara el punto de entrada en la app. |
| kore.app=true does not allow an @KoreModule entry point <!-- kore-d0006 kore-47a5732bea10 --> | Reserva `@KoreModule` para una feature. |
| kore.app only accepts true or false <!-- kore-d0007 kore-babf1273a2df --> | Usa `true` o `false`. |
| kore.start only accepts true or false <!-- kore-d0008 kore-200736c68537 --> | Usa `true` o `false`. |
| An app without @Kore needs kore.package to generate koreModules <!-- kore-d0009 kore-cf90b99fd723 --> | Configura `packageName` en el complemento o pasa `kore.package` a KSP. |
| This Gradle module uses Kore but has no entry point. Pass kore.moduleId (the com.keltam.kore plugin does this) or declare @KoreModule <!-- kore-d0010 kore-1e76e57b4aee --> | Aplica el complemento de Kore o pasa `kore.moduleId` a KSP. |
| kore.moduleId cannot be empty <!-- kore-d0011 kore-4a37db5db00e --> | Usa un ID único que no esté vacío ni contenga solo espacios en blanco. |
| Multiple hints have the same id '`<id>`': `<classes>` <!-- kore-d0012 kore-3c961eb90295 --> | Asigna un ID distinto a cada dependencia. |
| Multiple hints have the same class name `<class>`: `<ids>` <!-- kore-d0013 kore-0fcede5bd171 --> | Resuelve la colisión entre clases generadas de las dependencias. |
| kore.moduleId '`<id>`' conflicts with the hint for '`<other id>`' (`<class>`) <!-- kore-d0014 kore-85308f24c635 --> | Comprueba si se repite el ID o la clase generada y si alguna dependencia ya incluye ese ID. |
| kore.exclude lists `<id>`, but its hint was not found <!-- kore-d0015 kore-2c4849c3f93a --> | Corrige el ID o revisa qué dependencias puede ver KSP. |
| kore.exclude cannot remove `<id>` while `<ids>` remain included: each of these hints includes `<id>` <!-- kore-d0016 kore-4a9ce94887ce --> | Excluye también los módulos cuyas pistas incluyen ese ID o vuelve a compilarlos sin esa dependencia. |

### Design system

El detector resuelve las declaraciones con KSP y analiza las expresiones del código fuente con
un analizador léxico. En Kotlin Multiplatform, el complemento revisa `commonMain`. Si el detector
no puede identificar una declaración con certeza, emite un aviso que termina en «The identity could
not be determined with certainty.». Consulta las [reglas del sistema de diseño](guide.es.md#el-design-system).

| Mensaje | Qué hacer |
|---|---|
| @KoreTheme requires a @Composable function <!-- kore-d0017 kore-dc44983620fc --> | Agrega `@Composable` a la función. |
| @KoreTheme requires a top-level function <!-- kore-d0018 kore-efb58a389b09 --> | Declara la función fuera de clases y objetos. |
| @KoreTheme requires a public function <!-- kore-d0019 kore-f1146ab7b26a --> | Haz pública la función para que otros módulos puedan llamarla. |
| @KoreTheme does not allow a receiver <!-- kore-d0020 kore-141119db06fd --> | Quita el receptor de extensión. |
| @KoreTheme does not allow type parameters <!-- kore-d0021 kore-4432852b89a1 --> | Quita los parámetros de tipo del tema. |
| @KoreTheme does not support context parameters <!-- kore-d0022 kore-be7d54fa5faf --> | Quita los parámetros de contexto del tema. |
| @KoreTheme is overloaded. Kore calls it by name and cannot select the annotated overload. Rename it <!-- kore-d0023 kore-6e1b2851edcf --> | Usa un nombre único para el tema dentro del paquete, aunque las demás funciones no tengan `@KoreTheme`. |
| @KoreTheme requires content: @Composable () -> Unit as the last parameter <!-- kore-d0024 kore-d1c1a0232a34 --> | Termina la firma con `content: @Composable () -> Unit`. |
| @KoreTheme requires default values before content <!-- kore-d0025 kore-a411d4aeb40b --> | Da un valor por defecto a cada parámetro anterior a `content`. |
| Only one @KoreTheme is allowed per module <!-- kore-d0026 kore-44e6fb228970 --> | Conserva la anotación solo en el tema de la app. |
| `<file>`:N Reading `MaterialTheme.colorScheme` directly uses the Material theme. Read colors from the design system's theme object. <!-- kore-d0027 kore-6ff2ed0946a9 --> | Lee `colors` del tema de marca. |
| `<file>`:N Reading `MaterialTheme.typography` directly uses the Material theme. Read typography from the design system's theme object. <!-- kore-d0028 kore-37b7bffd2eff --> | Lee `typography` del tema de marca. |
| `<file>`:N Reading `MaterialTheme.shapes` directly uses the Material theme. Read shapes from the design system's theme object. <!-- kore-d0029 kore-0a08d12ba018 --> | Lee `shapes` del tema de marca. |
| `<file>`:N Color(...) hardcodes a color. Use a color role from `<Prefix>Theme.colors`. <!-- kore-d0030 kore-dc217e7b8416 --> | Elige un color semántico del tema. |
| `<file>`:N Color.`<color>` hardcodes a color. Use a color role from `<Prefix>Theme.colors`. <!-- kore-d0031 kore-86e514881d7c --> | Elige un color semántico del tema. |
| `<file>`:N isSystemInDarkTheme() queries the system. Read `<Prefix>Theme.isDark`. <!-- kore-d0032 kore-386a0b6a6853 --> | Consulta `<Prefix>Theme.isDark` para saber si el tema usa el modo oscuro. |
| `<file>`:N `<property>` hardcodes a typography property. Use a role from `<Prefix>Theme.typography`. <!-- kore-d0033 kore-ef33719a5bd5 --> | Elige un rol tipográfico de la marca. |
| `<file>`:N `<shape>`(...) hardcodes a dimension. Use a shape from `<Prefix>Theme.shapes`. <!-- kore-d0034 kore-49486c97f47b --> | Elige una forma del tema para el componente. |
| `<file>`:N copy(alpha = …) hardcodes opacity. Use a named Alpha value. <!-- kore-d0035 kore-4c0c125c7409 --> | Define la opacidad con un valor de `Alpha` que tenga nombre. |
| `<file>`:N @OutsideTheme requires a nonblank reason. Explain why this element is outside the theme. <!-- kore-d0036 kore-34f455aeaff9 --> | Agrega el motivo a la excepción. |
| `<file>`:N `<class>` requires @Immutable. Annotate the component's color class. <!-- kore-d0037 kore-b863f547e18f --> | Agrega `@Immutable` a la clase. |
| `<file>`:N `<class>` requires object `<object>` with fun colors returning `<class>`. Declare the component's color factory. <!-- kore-d0038 kore-2542ad53d638 --> | Declara la fábrica con su tipo de retorno exacto. |
| `<file>`:N `<X>` takes `<colors>`. Use the component's own colors, `<class>`. <!-- kore-d0039 kore-fd87f8a4ecf7 --> | Usa la clase de colores del componente. |

### ViewModels

Kore reconoce `@KoinViewModel` por su nombre calificado, en `org.koin.android.annotation` o
`org.koin.core.annotation`. Si KSP no puede resolver la anotación, comprueba el nombre corto.

| Mensaje | Qué hacer |
|---|---|
| @KoreModel must annotate a class <!-- kore-d0040 kore-1ef96f4c2d74 --> | Anota la clase del ViewModel con `@KoreModel`. |
| @KoreModel `<X>` must be a concrete class <!-- kore-d0041 kore-e75f909616e3 --> | Usa una clase concreta. Kore no admite clases `abstract` o `sealed`, interfaces ni declaraciones `object`. |
| @KoreModel `<X>` cannot be generic or inner because Koin calls its constructor <!-- kore-d0042 kore-b710c95aac2a --> | Quita los parámetros de tipo o mueve la clase `inner` al nivel superior del archivo y quita `inner`. |
| @KoreModel `<X>` must be public or internal because the generated Koin module instantiates it <!-- kore-d0043 kore-91e827137ee4 --> | Declara el ViewModel y los tipos que lo contienen como públicos o `internal`. |
| @KoreModel classes `<classes>` generate the same file `<file>`.kt <!-- kore-d0044 kore-59ba87713574 --> | Cambia el nombre o el paquete de una de las clases para que los nombres concatenados sean distintos. |
| `<X>` has both @KoreModel and @KoinViewModel, which would register it twice in Koin. Remove @KoinViewModel <!-- kore-d0045 kore-ce078add25da --> | Deja solo `@KoreModel`. |
| @KoreModel `<X>` must extend KoreViewModel <!-- kore-d0046 kore-ad05353d53fb --> | Extiende `KoreViewModel<S, I, E>`. |
| Could not read the intent (second type argument of KoreViewModel) of `<X>` <!-- kore-d0047 kore-a5c28ded1c55 --> | Revisa los imports del tipo `I`. Si falta alguno, KSP puede tener problemas para resolverlo. |
| Intent `<I>` of `<X>` must be sealed <!-- kore-d0048 kore-4a12d2906358 --> | Declara el tipo de intent como `sealed interface` o `sealed class`. |
| @KoreModel `<X>` needs a primary constructor for Koin to instantiate it <!-- kore-d0049 kore-2bf03b2a06c2 --> | Declara un constructor primario. |
| The constructor of @KoreModel `<X>` must be public or internal because the generated Koin module calls it <!-- kore-d0050 kore-cc465f24a24e --> | Declara el constructor como público o `internal`. |

### Acciones

| Mensaje | Qué hacer |
|---|---|
| @Action `<X>` is outside a class annotated with @KoreModel and would never be called <!-- kore-d0051 kore-e96a0cf05fd6 --> | Mueve la acción al ViewModel o anota el ViewModel con `@KoreModel`. |
| @Action `<X>` must be public (neither internal nor private) because generated code calls it <!-- kore-d0052 kore-e5a06f296d8c --> | Quita el modificador de visibilidad para que la acción sea pública. |
| @Action `<X>` does not support context parameters <!-- kore-d0053 kore-00de6afc00ed --> | Inyecta las dependencias en el constructor del ViewModel. |
| @Action `<X>` cannot be an extension or generic <!-- kore-d0054 kore-56252b827211 --> | Declara la acción como función miembro sin receptor de extensión ni parámetros de tipo. |
| @Action `<X>` does not specify an intent <!-- kore-d0055 kore-225aacefb418 --> | Indica qué intent maneja la acción con `@Action(Intent::class)`. |
| `<I>` in @Action `<X>` is not an intent of `<Root>` <!-- kore-d0056 kore-cbee0e5ac020 --> | Usa intents de la jerarquía sellada del ViewModel. |
| The parameter of @Action `<X>` must be `<T>` <!-- kore-d0057 kore-46c48ac018c0 --> | Usa el tipo del intent o un supertipo común si la acción maneja varios intents. El parámetro no puede admitir `null`. |
| Intent `<I>` has multiple @Action handlers in `<X>` <!-- kore-d0058 kore-477522dd77f8 --> | Deja una sola acción para ese intent. |
| Missing @Action for intent `<I>` in `<X>` <!-- kore-d0059 kore-cc8848be5a3a --> | Agrega una acción para el intent o usa una `@Action` que maneje el tipo sellado que lo contiene. |
| The @Action for `<I>` would never be called because an @Action on an enclosing sealed type already handles it <!-- kore-d0060 kore-56018a5c1652 --> | Quita una de las dos acciones. |

### Navegación

| Mensaje | Qué hacer |
|---|---|
| @KoreScreen requires a @Composable function <!-- kore-d0061 kore-f168c2e6cab7 --> | Agrega `@Composable` a la función que registra el destino. |
| @KoreScreen does not support context parameters <!-- kore-d0062 kore-58618dc3a377 --> | Obtén el contexto dentro del composable. |
| @KoreScreen requires an accessible top-level composable without a receiver or type parameters <!-- kore-d0063 kore-48282effe942 --> | Declara una función de nivel superior pública o `internal`, sin receptor ni parámetros de tipo. |
| @KoreScreen is overloaded. Kore calls it by name and cannot select the annotated overload. Rename it <!-- kore-d0064 kore-2d59c0a02c71 --> | Dale a la pantalla un nombre único en el paquete y conserva el sufijo `Screen`. |
| @KoreScreen requires a name of the form `<X>Screen` with a nonempty base <!-- kore-d0065 kore-64abb1cc12ba --> | Usa, por ejemplo, `NotesScreen` para cualquier tipo de destino. |
| @KoreScreen does not accept KoreViewModel parameters. Kore resolves the ViewModel by name <!-- kore-d0066 kore-f7bf057dec92 --> | Quita el parámetro y usa `Stateful<XViewModel> { … }`. |
| Could not find `<VM>`. Declare the ViewModel in the same package as `<screen>` <!-- kore-d0067 kore-e857484405e7 --> | Declara `<X>ViewModel` en el paquete de `<X>Screen`. |
| ViewModel `<VM>` must be accessible from the generated registry <!-- kore-d0068 kore-a80f59a7ec07 --> | Usa una clase pública o una clase `internal` del mismo módulo. |
| `<VM>` must be a concrete, non-generic class extending KoreViewModel <!-- kore-d0069 kore-e9d7fba195b3 --> | Declara una subclase concreta sin parámetros de tipo. |
| Missing @KoreModel on `<VM>` <!-- kore-d0070 kore-83b02cd4c9a5 --> | Anota el ViewModel con `@KoreModel`. |
| @KoreScreen parameter `<P>` needs a default value <!-- kore-d0071 kore-e8e9d82bfa85 --> | Agrega un valor por defecto al parámetro. |
| The @KoreScreen route must be accessible from the generated registry <!-- kore-d0072 kore-3d719a0a257b --> | Declara un tipo que el registro pueda referenciar. |
| @KoreScreen route `<R>` must be @Serializable <!-- kore-d0073 kore-573bf12d143e --> | Anota la ruta con `@Serializable` y activa la serialización de Kotlin. |
| @KoreScreen route `<R>` must be a concrete, non-generic class or an object <!-- kore-d0074 kore-f0b9f28c2b50 --> | Usa una clase concreta sin parámetros de tipo ni modificador `inner`, o un objeto. |
| The @KoreScreen graph must be an accessible KoreGraph object <!-- kore-d0075 kore-672b1ee68f58 --> | Declara un objeto que extienda `KoreGraph`. |
| Missing deepLink on @KoreScreen. Use deepLink = "<pattern>" or KoreScreen.NO_LINK <!-- kore-d0076 kore-4bdce13c6ea6 --> | Usa el patrón sugerido, adáptalo o excluye la pantalla con `KoreScreen.NO_LINK`. |
| Invalid deepLink pattern: '<pattern>' <!-- kore-d0077 kore-73f1185e9285 --> | Separa los segmentos literales o los marcadores `{campo}` con `/`. Omite el esquema, el host, los parámetros de consulta y la barra inicial. No repitas campos. |
| deepLink field '<field>' does not exist on the route <!-- kore-d0078 kore-e35b1eb10715 --> | Usa el nombre serial de un campo de la ruta. |
| The required deepLink field needs a valid serial name for a placeholder <!-- kore-d0079 kore-1accb1f39c3a --> | Elige un nombre serial que puedas usar como `{campo}` en la ruta. |
| Missing required fields in the deepLink path: <fields>. Use deepLink = "<pattern>" <!-- kore-d0080 kore-a8382af73b02 --> | Incluye cada campo obligatorio en la ruta como `{campo}`, también los que llevan `@Required` aunque tengan valor por defecto. Los campos opcionales pueden ir como parámetros de consulta. |
| @WithTransition is only allowed on Screen destinations <!-- kore-d0081 kore-84980f41af7a --> | Aplica la transición a una pantalla. |
| @InShell and @NoShell cannot be used on the same screen <!-- kore-d0082 kore-11cef38ac25f --> | Elige una de las dos anotaciones. |
| @Guarded needs an accessible guard key declared as an object <!-- kore-d0083 kore-3f1b54068c4d --> | Declara un objeto accesible que implemente `KoreGuardKey`. |
| @Guarded repeats key `<X>` on the same screen <!-- kore-d0084 kore-88e6ac09fd9e --> | Declara esa clave una vez. |
| @`<Annotation>` needs an accessible navigation key declared as an object <!-- kore-d0085 kore-ceedb63c836e --> | Declara una clave visible del tipo que requiere la anotación. |
| @KoreGuard requires a class that implements Guard <!-- kore-d0086 kore-76e0ec71c6b5 --> | Implementa `Guard` en una clase que Koin pueda construir. |
| @KoreShell does not support context parameters <!-- kore-d0087 kore-2fe04c4a07cd --> | Obtén el contexto dentro del composable. |
| @KoreShell requires a top-level @Composable function with content: @Composable () -> Unit and defaults for all other parameters <!-- kore-d0088 kore-6e9867bbab30 --> | Declara una función `@Composable` de nivel superior con `content: @Composable () -> Unit` y valores por defecto para los demás parámetros. |
| @KoreTransition requires an accessible object that implements NavTransition <!-- kore-d0089 kore-2e95a6af6978 --> | Declara un objeto visible que implemente `NavTransition`. |
| Navigation key `<X>` has multiple implementations: `<implementations>` <!-- kore-d0090 kore-c9b32951294c --> | Conserva una implementación por clave y reserva las claves incorporadas. |
| Missing implementation for navigation key `<X>` <!-- kore-d0091 kore-bd2d7c8a4107 --> | Registra su implementación e incluye el módulo en la app. |
| Route `<R>` is registered more than once: `<modules>` <!-- kore-d0092 kore-1ebe493b71bd --> | Conserva un destino por clase de ruta. |
| Route serial name '`<X>`' is ambiguous: `<routes>` <!-- kore-d0093 kore-183d8deef332 --> | Asigna nombres seriales distintos con `@SerialName`. |
| @Action `<X>` allows only one Navigator <!-- kore-d0094 kore-38e3d242f2e3 --> | Declara un único parámetro `Navigator`. |
| The Navigator of @Action `<X>` cannot be nullable <!-- kore-d0095 kore-907860e9acaa --> | Declara `Navigator` sin `?`. |
| The Navigator of @Action `<X>` cannot be vararg <!-- kore-d0096 kore-780c2e7db952 --> | Quita `vararg`. |
| The Navigator of @Action `<X>` must follow the intent <!-- kore-d0097 kore-8e4b122b5a6e --> | Coloca `Navigator` al final de la firma, después del intent si lo hay. |
| @Action `<X>` takes the intent or no argument, with an optional trailing Navigator <!-- kore-d0098 kore-e3e556f367d9 --> | Acepta el intent u omítelo. Si la acción necesita un `Navigator`, decláralo al final. |
| Type `<T>` for `<argument>` in @Action `<X>` must be accessible from the generated dispatch code <!-- kore-d0099 kore-992c75d82ffe --> | Haz visible el tipo declarado en `navigatesTo` o `returnsResult`. |
| Route `<R>` in navigatesTo on @Action `<X>` must be @Serializable <!-- kore-d0100 kore-15698878694e --> | Anota la clase de ruta con `@Serializable`. |
| Generating the shell, transition and guard registry requires kore-navigation <!-- kore-d0101 kore-6d2f2d9a1152 --> | Agrega `kore-navigation` al módulo. |

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Missing kore-navigation. @KoreScreen appears in the spec without generated destinations. <!-- kore-d0102 kore-77e747d291c8 --> | Agrega `kore-navigation` al módulo para generar destinos. | El módulo declara pantallas, pero no incluye `kore-navigation`. |
| The screen's UiState is missing @Serializable. The driver only publishes its shape. <!-- kore-d0103 kore-d31081652538 --> | Anota el estado con `@Serializable` si necesitas ver sus valores en el driver. | El módulo incluye `kore-driver` y la pantalla expone un estado sin `@Serializable`. |
| The UiEffect is missing @Serializable. The driver only publishes its type. <!-- kore-d0216 --> | Anota el efecto y sus variantes con `@Serializable`. | El módulo incluye `kore-driver` y falta la anotación en la raíz o en una variante del efecto. |
| UiEffect type `<type>` `<reason>`. The driver only publishes its type. <!-- kore-d0217 --> | Usa una jerarquía sellada con hojas finales, una clase final o un objeto. Quita los parámetros de tipo de la raíz y las hojas. Tanto los tipos como sus contenedores deben ser públicos o `internal` del mismo módulo. | La raíz o una hoja es genérica, inaccesible o permite subclases fuera de una jerarquía sellada. |

### Intents serializables

| Mensaje | Qué hacer | Cuándo sale |
|---|---|---|
| Missing kotlinx-serialization-json in the module of `<root>`. Dispatch by type and JSON is disabled. <!-- kore-d0104 kore-a67c0a35533b --> | Agrega `kotlinx-serialization-json` al módulo. | La raíz y las variantes concretas son serializables, pero falta la dependencia JSON. |
| Intent hierarchy `<root>` is partially serializable. Missing @Serializable on `<types>`. Dispatch by type and JSON is disabled. <!-- kore-d0105 kore-e9ffdbd83266 --> | Anota la raíz sellada y todas las variantes concretas con `@Serializable`. | Solo una parte de la jerarquía requerida está anotada. |
| Open polymorphism for `<type>` does not validate the constraints on `<subclass>` <!-- kore-d0106 kore-dc535be6807b --> | Usa una jerarquía sellada serializable para validar las variantes. | KSP ve una subclase con restricciones en el módulo. |

### Restricciones de campos

| Mensaje | Qué hacer |
|---|---|
| `<field>`: cannot resolve the type of the constrained field <!-- kore-d0107 kore-ff59801c1a0a --> | Corrige el tipo o sus imports. |
| `<field>`: @`<Min or Max>` requires a signed integer <!-- kore-d0108 kore-733093fc57ab --> | Usa `Byte`, `Short`, `Int` o `Long`. |
| `<field>`: @Min must be less than or equal to @Max <!-- kore-d0109 kore-1d006049366b --> | Usa un mínimo menor o igual que el máximo. |
| `<field>`: @`<DecimalMin or DecimalMax>` requires a Float or Double <!-- kore-d0110 kore-8eb01ffa2555 --> | Usa `Float` o `Double`. |
| `<field>`: @`<DecimalMin or DecimalMax>` requires a finite bound <!-- kore-d0111 kore-b11ac9be49e3 --> | Usa un valor finito. |
| `<field>`: @DecimalMin must be less than or equal to @DecimalMax <!-- kore-d0112 kore-e908b12cfa47 --> | Usa un mínimo menor o igual que el máximo. |
| `<field>`: @`<Length, Pattern or NotBlank>` requires a String <!-- kore-d0113 kore-aeeac4d11d64 --> | Aplica la anotación a un `String`. |
| `<field>`: @Size requires a list or set <!-- kore-d0114 kore-76667b22fb70 --> | Aplica la anotación a una lista o a un conjunto. |
| `<field>`: @`<Length or Size>` requires nonnegative bounds and min ≤ max <!-- kore-d0115 kore-3427048ba711 --> | Usa límites no negativos y asegúrate de que `min ≤ max`. |
| `<field>`: @Pattern requires @Length(max = …) on the same field, for example @Length(max = 100) <!-- kore-d0116 kore-9372fe52b7ad --> | Agrega `@Length(max = …)` al mismo campo. |
| `<field>`: @Pattern contains an invalid regex or one outside the common subset of Kotlin Regex and ECMA-262 <!-- kore-d0117 kore-1a7c3f4bd1a1 --> | Corrige la sintaxis y usa el subconjunto admitido. |
| `<field>`: @Pattern contains a regex at risk of catastrophic backtracking: a quantified group with nested quantifiers or potentially overlapping alternatives <!-- kore-d0118 kore-c3cf0b6bf667 --> | Acota la repetición externa o simplifica el grupo. |

### Clientes HTTP de Ktor

Activa `networking()` en el módulo donde declares las funciones con `@HttpClientInstance`.
Define cada una en el nivel superior del archivo, con visibilidad pública o `internal` y un nombre
único en el paquete. Debe devolver un `io.ktor.client.HttpClient` no nulo. No puede llevar `suspend`,
receptor, parámetros de tipo ni parámetros de contexto. Kore busca en Koin las dependencias obligatorias,
respeta `@Named` y deja que Kotlin aplique los valores por defecto.

Si omites el nombre o usas `""`, Kore registra el cliente sin calificador. Si solo escribes espacios,
la compilación falla. Para cualquier otro nombre, Kore usa `named(name)`. Al compilar la app, Kore lee
las pistas y los manifiestos de las features para comprobar que entre todos los módulos que carga la
app haya como máximo un cliente por nombre y uno por defecto.

| Diagnóstico | Cómo resolverlo |
|---|---|
| @HttpClientInstance must annotate a function that returns HttpClient <!-- kore-d0119 kore-0c0420a2b56f --> | Anota la función que crea el cliente. |
| @HttpClientInstance `<X>` must be a top-level function <!-- kore-d0120 kore-cab287abeb82 --> | Mueve la función al nivel superior del archivo. |
| @HttpClientInstance `<X>` must be public or internal because the generated Koin module calls it <!-- kore-d0121 kore-6d4dabc6f904 --> | Declara la función como pública o `internal`. |
| @HttpClientInstance `<X>` does not support context parameters <!-- kore-d0122 kore-afee79ce6dd8 --> | Declara las dependencias como parámetros ordinarios. |
| @HttpClientInstance `<X>` cannot be an extension or generic <!-- kore-d0123 kore-5d43bbeef829 --> | Quita el receptor y los parámetros de tipo. |
| @HttpClientInstance `<X>` cannot be suspend because Koin calls it from a non-suspending block <!-- kore-d0124 kore-3156c408fbdb --> | Crea el cliente desde una función sin suspensión. |
| @HttpClientInstance `<X>` must return HttpClient <!-- kore-d0125 kore-ad5f3a1b9375 --> | Devuelve un `io.ktor.client.HttpClient` no nulo. |
| @HttpClientInstance `<X>` is overloaded. Kore calls it by name and cannot select the annotated overload. Rename it <!-- kore-d0126 kore-3324118ad0ae --> | Dale un nombre único en el paquete. |
| The default HttpClient is declared more than once: … <!-- kore-d0127 kore-b7af23534bf9 --> | Da un nombre a los demás clientes. |
| The HttpClient named "`<n>`" is declared more than once: … <!-- kore-d0128 kore-c53572d4ea69 --> | Cambia uno de los nombres que enumera el diagnóstico. |

### Fuentes remotas HTTP

Activa `networking()` en el módulo de datos. Declara una interfaz pública o `internal` con el nombre
`<Base>RemoteDS`. Debe ser accesible desde el código que genera Kore y no puede tener parámetros
de tipo ni propiedades. Declara cada función abstracta con `suspend`, exactamente una anotación de
método HTTP y el tipo de retorno `NetworkOutput<T>` o su equivalente `Output<T, NetworkError>`.
Usa una sola anotación HTTP por parámetro. La implementación hereda las funciones auxiliares que
definas con cuerpo.

```kotlin
@RemoteDS(client = "notes")
interface NotesRemoteDS {
    @Get(path = "notes/{id}")
    @Headers("Accept: application/json")
    suspend fun note(@Path id: String, @Query tag: List<String>?): NetworkOutput<Note>

    @Post(path = "notes")
    suspend fun create(@Body draft: DraftNote): NetworkOutput<Note>
}

@Serializable
data class NoteDto(val text: String)

@DtoMapper
fun NoteDto.toNote(): Note = Note(text = text)

@DtoMapper
fun DraftNote.toDraftNoteDto(): DraftNoteDto = DraftNoteDto(text = text)
```

Kore escribe `internal class NotesRemoteDSImpl` en el paquete de la interfaz y registra
`factory<NotesRemoteDS> { NotesRemoteDSImpl(client = get(named("notes")), errorMapper = getOrNull()) }`.
Para una interfaz anidada, Kore concatena los nombres simples con guiones bajos,
como `Outer_NotesRemoteDSImpl`. Declara el cliente con `@HttpClientInstance(name = "notes")`
en un módulo que cargue la app. Si omites `client` en `@RemoteDS`, la fábrica usa el cliente que
registraste con `@HttpClientInstance` sin nombre. Kore comprueba que el cliente exista al leer
las pistas y los manifiestos de la app. Si anotas una clase con `@RemoteDS`,
Kore registra una fábrica que llama a su constructor.

- `@Get`, `@Post`, `@Put`, `@Patch` y `@Delete` indican el método y la ruta relativa a la URL base
  de Ktor. Omite la barra inicial (`/`).
- `@Path` sustituye cada marcador `{name}` por un valor no nulo que Kore codifica como segmento de ruta.
- `@Query` agrega un parámetro de consulta. Si recibe un `Iterable`, repite el nombre por cada elemento.
  Omite los parámetros nulos.
- `@Header` agrega una cabecera dinámica cuando el valor del parámetro no es nulo.
- `@Headers` agrega cabeceras fijas a la función con el formato `"Name: value"`.
- `@Body` envía el cuerpo en JSON con el complemento `ContentNegotiation` del cliente. Usa como máximo un
  `@Body` por función y únicamente con `@Post`, `@Put` o `@Patch`.
- `@Url` indica una URL completa con un `String` o un `Url` no nulo. Deja vacía la ruta en la anotación del método.

`@Path`, `@Query` y `@Header` usan el nombre del parámetro de Kotlin si se omite su argumento.
Kore envuelve la petición en `safeApiCall` con el `NetworkErrorMapper` opcional de Koin.
Comprueba el estado antes de decodificar la respuesta. Para `NetworkOutput<Unit>`, omite la
decodificación.

En la versión 4 de la especificación de Kore, `apis[].client` identifica al cliente HTTP. La CLI
también lee las versiones 2 y 3. El códec de Kotlin de `kore-spec` solo acepta la versión 4.

`@DtoMapper` marca una extensión pública o `internal` de primer nivel y del mismo módulo
que la interfaz. Su nombre es `to<ReturnTypeSimpleName>`. Por ejemplo, una extensión que
devuelve `Page<Note>` se llama `toPage`. Declárala sin `suspend` y sin parámetros de valor,
de tipo ni de contexto. Kore compara los tipos completos para elegir el mapeador.

- Para `NetworkOutput<T>`, Kore busca mapeadores que devuelven `T` y cuyo receptor
  es serializable. Para `List<T>`, busca primero un mapeador de la lista y luego uno
  de `T` para cada elemento. Con un mapeador compatible, Kore decodifica el receptor
  y aplica el mapeador. Si no encuentra ninguno, decodifica directamente el tipo declarado si
  es serializable.
- Para `@Body`, Kore busca mapeadores cuyo receptor coincide con el tipo del parámetro
  y cuyo retorno es serializable. Con un mapeador compatible, envía el resultado. Si no encuentra
  ninguno, envía directamente el tipo declarado si es serializable.
- El mapeador compatible tiene prioridad aunque el tipo declarado sea serializable.
  Si hay varios candidatos en la misma búsqueda, Kore informa la ambigüedad y enumera sus firmas.
- Para un cuerpo, una respuesta o un elemento de lista anulable, Kore busca por su tipo
  no nulo y aplica el mapeador con `?.let`. Un cuerpo nulo se envía como JSON `null`.
- Los tipos que viajan por JSON incluyen clases `@Serializable`, enums, primitivos y
  colecciones `List`, `Set` y `Map` con argumentos serializables. En el nivel superior,
  Kore pasa `String` y `ByteArray` por un árbol JSON para que `ContentNegotiation` del cliente
  los procese como cadena JSON y arreglo de bytes, respectivamente.
- Los fallos de un mapeador de DTO producen `NetworkError.Serialization`. La cancelación se propaga.
  Si la cadena de causas contiene un `Error`, se propaga la excepción original, salvo cuando ese
  `Error` es el envoltorio de un rechazo de `fetch` en Web. Consulta
  [Resultados y errores](https://docs.keltam.com/kore/es/guides/networking/#resultados-y-errores).

| Diagnóstico | Cómo resolverlo |
|---|---|
| @RemoteDS `<X>` needs kore-networking. Enable networking() in the Kore plugin <!-- kore-d0129 kore-64ec35cde19e --> | Activa `networking()`. |
| @RemoteDS `<X>` must be named <Base>RemoteDS <!-- kore-d0130 kore-098f592c24eb --> | Usa un nombre de interfaz que termine en `RemoteDS` y tenga un prefijo. |
| @RemoteDS `<X>` requires an accessible public or internal interface without type parameters <!-- kore-d0131 kore-bf6a165adf74 --> | Declara una interfaz accesible sin parámetros de tipo. |
| @RemoteDS `<X>` does not support properties <!-- kore-d0132 kore-2b536946d401 --> | Declara operaciones mediante funciones. |
| @RemoteDS `<X>` only supports client on an interface <!-- kore-d0133 kore-939a4610cef2 --> | Quita `client` de la clase. |
| @RemoteDS `<X>` must be suspend <!-- kore-d0134 kore-6dbe2cf14183 --> | Declara la función con `suspend`. |
| @RemoteDS `<X>` requires an accessible function without a receiver, type parameters or context parameters <!-- kore-d0135 kore-834f086a8e06 --> | Usa una función accesible sin receptor, parámetros de tipo ni parámetros de contexto. |
| @RemoteDS `<X>` requires exactly one HTTP method annotation <!-- kore-d0136 kore-0c97c404b704 --> | Elige un método HTTP. |
| @RemoteDS `<X>` must return NetworkOutput<T> <!-- kore-d0137 kore-d7c00f07e2c9 --> | Usa `NetworkOutput<T>` o `Output<T, NetworkError>`. |
| @RemoteDS `<X>` requires named parameters <!-- kore-d0138 kore-76332e406e35 --> | Declara los nombres de los parámetros. |
| @RemoteDS `<X>` parameter `<p>` requires exactly one HTTP parameter annotation <!-- kore-d0139 kore-368918c07c51 --> | Elige una sola anotación entre `@Path`, `@Query`, `@Header`, `@Body` y `@Url`. |
| @RemoteDS `<X>` cannot resolve the type of `<p>` <!-- kore-d0140 kore-c78d7a5d9a69 --> | Resuelve el tipo del parámetro en el módulo. |
| @RemoteDS `<X>` parameter `<p>` cannot be vararg <!-- kore-d0141 kore-daad85e86554 --> | Quita `vararg`. Para enviar varios valores con `@Query`, usa un `Iterable`. |
| @RemoteDS `<X>` @Path requires a non-null parameter <!-- kore-d0142 kore-4afa7c4bc64e --> | Usa un tipo que no admita `null` para el parámetro de ruta. |
| @RemoteDS `<X>` @Url requires a non-null String or Url <!-- kore-d0143 kore-b528a6ccc621 --> | Usa un `String` o un `Url` que no admita `null` para la URL dinámica. |
| @RemoteDS `<X>` @Header has an invalid name: `<name>` <!-- kore-d0144 kore-a6821001521b --> | Usa un nombre de cabecera HTTP válido. |
| @RemoteDS `<X>` allows only one @Url <!-- kore-d0145 kore-fff2b30cc3b6 --> | Conserva un parámetro de URL dinámica. |
| @RemoteDS `<X>` @Url requires an empty path <!-- kore-d0146 kore-c653be1356ff --> | Omite la ruta del método HTTP. |
| @RemoteDS `<X>` an empty path requires @Url <!-- kore-d0147 kore-2d122ba6b07b --> | Declara una ruta relativa o una URL dinámica. |
| @RemoteDS `<X>` requires a path relative to the base URL without a leading / <!-- kore-d0148 kore-2f3d5223d83b --> | Usa una ruta como `notes/{id}`. |
| @RemoteDS `<X>` requires a relative HTTP path with {name} placeholders <!-- kore-d0149 kore-f59edc42c6dd --> | Mueve la URL completa a `@Url` y los parámetros de consulta a `@Query`. |
| @RemoteDS `<X>` repeats a @Path name <!-- kore-d0150 kore-a81c981257a0 --> | Usa un parámetro por marcador. |
| @RemoteDS `<X>` has placeholders without @Path: … <!-- kore-d0151 kore-e2725be6ebce --> | Agrega el parámetro que reemplaza cada marcador. |
| @RemoteDS `<X>` has @Path parameters without placeholders: … <!-- kore-d0152 kore-c5d6b98e50bc --> | Agrega los marcadores a la ruta o ajusta los parámetros. |
| @RemoteDS `<X>` allows only one @Body <!-- kore-d0153 kore-342b6bd89355 --> | Agrupa los campos del cuerpo en un DTO. |
| @RemoteDS `<X>` @Get does not support @Body <!-- kore-d0154 kore-073fa3bffd18 --> | Usa parámetros de consulta o un método que admita cuerpo. |
| @RemoteDS `<X>` @Delete does not support @Body <!-- kore-d0155 kore-e33d66f1145b --> | Usa parámetros de ruta o un método que admita cuerpo. |
| @RemoteDS `<X>` has a malformed @Headers entry: `<header>`. Use "Name: value" <!-- kore-d0156 kore-322d2717d833 --> | Ajusta el formato y el nombre de la cabecera fija. |
| @RemoteDS `<X>` requires a serializable @Body. Declare @DtoMapper fun … with a serializable return type <!-- kore-d0157 kore-3dcf495adf32 --> | Usa un tipo serializable o convierte el cuerpo con un mapeador de DTO. |
| @RemoteDS `<X>` requires a serializable response. Declare @DtoMapper fun … with a serializable receiver <!-- kore-d0158 kore-767201505445 --> | Usa un tipo serializable o convierte la respuesta con un mapeador de DTO. |
| @RemoteDS `<X>` has an ambiguous response @DtoMapper: … <!-- kore-d0159 kore-fa537b70882e --> | Conserva un mapeador para ese retorno exacto. |
| @RemoteDS `<X>` has an ambiguous request body @DtoMapper: … <!-- kore-d0160 kore-90da08d3bde1 --> | Conserva un mapeador para ese receptor exacto. |
| @RemoteDS `<X>` requests the default HttpClient (from `<id>`), but neither the app nor its features declare it with @HttpClientInstance <!-- kore-d0161 kore-97008e46c40c --> | Registra el cliente por defecto o selecciona un cliente con nombre. |
| @RemoteDS `<X>` requests the HttpClient named "`<n>`" (from `<id>`), but neither the app nor its features declare it with @HttpClientInstance <!-- kore-d0162 kore-07f4f36b2f07 --> | Registra el cliente solicitado en un módulo que cargue la app. |

### Mappers DTO

| Mensaje | Qué hacer |
|---|---|
| @DtoMapper `<X>` must be a public or internal top-level extension without parameters, type parameters or suspend <!-- kore-d0163 kore-189a48a650e3 --> | Declara una extensión de nivel superior pública o `internal`, sin parámetros de valor, de tipo ni de contexto y sin `suspend`. |
| @DtoMapper `<X>` requires resolved receiver and return types <!-- kore-d0164 kore-dfeb7cfb6603 --> | Resuelve ambos tipos en el módulo. |
| @DtoMapper `<X>` must be named `<name>` <!-- kore-d0165 kore-3654aaa3768c --> | Usa `to` seguido del nombre simple del tipo de retorno. |

### Casos de uso

Las reglas de nombres para `<Base>Params` y `<Base>Result` se aplican a los tipos que declaras en
el mismo paquete que el caso de uso, pero fuera de él. La CLI declara `Params` y `Result` dentro
del caso de uso, por lo que `SaveUC.Params` y `SaveUC.Result` son válidos. En los parámetros, Kore
solo comprueba el tipo exterior. En el tipo de retorno, también revisa los argumentos de tipo.

| Mensaje | Qué hacer |
|---|---|
| @UseCase `<X>` must be named <Base>UC <!-- kore-d0166 kore-e7c78b507995 --> | Elige un nombre base y agrega el sufijo `UC`. |
| @UseCase `<X>` must declare exactly one public operator fun invoke <!-- kore-d0167 kore-87484714bea1 --> | Declara un único `operator fun invoke` público. |
| @UseCase `<X>` must declare member `<member>` as private <!-- kore-d0168 kore-d45bd1cd7d53 --> | Haz que el miembro sea privado o muévelo fuera del caso de uso. |
| @UseCase `<X>` allows at most one invoke parameter whose class is in the same package <!-- kore-d0169 kore-89300601f702 --> | Agrupa en un solo parámetro de `invoke` los valores cuyos tipos pertenecen al paquete del caso de uso. |
| @UseCase `<X>`: parameter class `<type>` must be named `<expected name>` <!-- kore-d0170 kore-38b08ee3cba8 --> | Usa `<Base>Params` para una clase que declares en el mismo paquete, fuera del caso de uso. |
| @UseCase `<X>`: result class `<type>` must be named `<expected name>` <!-- kore-d0171 kore-2f7bf866f030 --> | Si declaras el tipo de resultado en el mismo paquete y fuera del caso de uso, llámalo `<Base>Result`, aunque lo uses dentro de `Result`. |

### Repositorios

| Mensaje | Qué hacer |
|---|---|
| @Repository `<X>` must be named <Base>RepositoryImpl <!-- kore-d0172 kore-f7907b2bf021 --> | Elige un nombre base y agrega el sufijo `RepositoryImpl`. |
| @Repository `<X>` must directly implement exactly one `<expected name>` interface <!-- kore-d0173 kore-3b62a2e6f8b9 --> | Implementa directamente una interfaz con el nombre de la clase sin `Impl`. |
| @Concurrent `<X>` belongs on a @Repository implementation <!-- kore-d0174 kore-9950c934dd51 --> | Mueve la anotación a la clase con `@Repository` o a la función que sobrescribe. |
| @QueueKey `<X>` belongs on a @Repository implementation <!-- kore-d0175 kore-0d073359fb4b --> | Anota un parámetro de la función que implementa el contrato del repositorio. |
| @SharedQueue `<X>` belongs on a @Repository implementation <!-- kore-d0176 kore-af0c1cb2e4cc --> | Anota la función que sobrescribes en la implementación del repositorio. |
| @Concurrent `<X>` must override a function of `<repository>` <!-- kore-d0177 kore-0cf2250f333d --> | Anota la función que sobrescribes en la implementación del repositorio. |
| @QueueKey `<X>` must override a function of `<repository>` <!-- kore-d0178 kore-81081afa0456 --> | Anota un parámetro de una función que sobrescriba la del contrato. |
| @SharedQueue `<X>` must override a function of `<repository>` <!-- kore-d0179 kore-4484f6372c8e --> | Anota la función que sobrescribes en la implementación del repositorio. |
| @Concurrent `<X>` is redundant. The function already bypasses the queue <!-- kore-d0180 kore-87c66c4b8f7f --> | Quita la anotación redundante. |
| @QueueKey `<X>` requires a queued function <!-- kore-d0181 kore-483b98b7a9d2 --> | Usa la anotación en un parámetro de una función en cola. |
| @SharedQueue `<X>` requires a queued function <!-- kore-d0182 kore-34e41b5cc0b6 --> | Usa la anotación en una función en cola. |
| @QueueKey `<X>`(`<p>`) requires a type with structural equality <!-- kore-d0183 kore-590c50b134ea --> | Elige un tipo admitido y mantén estables la igualdad y el código hash durante la espera y la ejecución. |
| @SharedQueue `<X>` needs a marker class with a fully qualified name <!-- kore-d0184 kore-7f2222cdf0cf --> | Declara un tipo marcador con nombre calificado. |
| @SharedQueue `<X>`: functions with `<marker>` share a queue only if they use the same @QueueKey parameters (same count and types in the same order) or none <!-- kore-d0185 kore-1da93e41b575 --> | Usa la misma cantidad de claves y los mismos tipos en el mismo orden. |
| @Repository `<X>` needs kore-sync. Apply the Kore plugin or add kore-sync to the classpath. @Concurrent bypasses the queue <!-- kore-d0186 kore-ebe5a1352d4a --> | Aplica el complemento de Kore o agrega `kore-sync` al classpath. |
| @Repository `<X>` has a signature Kore cannot reproduce: mark the function with @Concurrent <!-- kore-d0187 kore-5bf79ce20b95 --> | Marca la función con `@Concurrent`. |
| @Repository `<X>` cannot generate `<type>`: … <!-- kore-d0188 kore-18d4655d5656 --> | Resuelve el conflicto con el nombre del envoltorio generado. |

### Fuentes de datos

El módulo que registra una fuente de datos necesita un ID. Puedes definir la anotación personalizada
con `@DataSource` en otro módulo sin ID.

| Mensaje | Qué hacer |
|---|---|
| The @DataSource annotation `<X>` must end in DS <!-- kore-d0189 kore-d47518fb6326 --> | Dale a la anotación el sufijo `DS`. |
| `<X>` has multiple data source annotations: `<annotations>` <!-- kore-d0190 kore-a13ff455d59d --> | Deja una sola anotación de fuente de datos. |
| Data source `<X>` must end in `<suffix>` <!-- kore-d0191 kore-e1261437302b --> | Termina el nombre de la clase con el nombre de la anotación. |

### Calificadores de Koin

| Mensaje | Qué hacer |
|---|---|
| @Single: the name cannot be blank. Omit it for an unnamed registration <!-- kore-d0192 kore-2fc1e9b32c04 --> | Omite `name` o indica un nombre con al menos un carácter distinto de un espacio. |
| @Factory: the name cannot be blank. Omit it for an unnamed registration <!-- kore-d0193 kore-0a59e68c6af2 --> | Omite `name` o indica un nombre con al menos un carácter distinto de un espacio. |
| @HttpClientInstance: the name cannot be blank. Omit it for an unnamed registration <!-- kore-d0194 kore-eb20cd82e2da --> | Omite `name` para el cliente por defecto o indica un nombre válido. |
| @Named: the name cannot be blank. Omit it for an unnamed registration <!-- kore-d0195 kore-02781de5c618 --> | Quita `@Named` para pedir la dependencia sin nombre o indica el nombre del registro. |

### `@Single` y `@Factory`

En estas tablas, `<registration>` representa la anotación seguida por el nombre de la declaración
(por ejemplo, `@Single example.Client`).

| Mensaje | Qué hacer |
|---|---|
| `<registration>`: `<type>` in binds must be a supertype of the class <!-- kore-d0196 kore-4d748a4fc130 --> | Deja solo supertipos de la clase en `binds`. |
| `<registration>` must be a top-level function <!-- kore-d0197 kore-088a2f070806 --> | Mueve la función al nivel superior del archivo. |
| `<registration>` must be public or internal because the generated Koin module calls it <!-- kore-d0198 kore-74ca938bdc1a --> | Declara la función como pública o `internal`. |
| @Single `<X>` does not support context parameters <!-- kore-d0199 kore-987c8cca9380 --> | Declara las dependencias como parámetros ordinarios. |
| @Factory `<X>` does not support context parameters <!-- kore-d0200 kore-99bfc9b5b885 --> | Declara las dependencias como parámetros ordinarios. |
| `<registration>` cannot be an extension or generic <!-- kore-d0201 kore-0f4e0cdddb56 --> | Quita el receptor de extensión y los parámetros de tipo. |
| `<registration>` cannot be suspend because Koin calls it from a non-suspending block <!-- kore-d0202 kore-42fc97418e08 --> | Quita `suspend` y ejecuta las operaciones que puedan suspenderse después de crear la dependencia. |
| `<registration>` does not support binds on a function <!-- kore-d0203 kore-70340ad92df5 --> | Quita `binds` y devuelve el tipo que quieras registrar. |
| `<registration>` must return a resolved, non-null type other than Unit or Nothing <!-- kore-d0204 kore-96a4b26d698c --> | Devuelve un tipo que KSP pueda resolver, que no admita `null` y que sea distinto de `Unit` y `Nothing`. |
| `<registration>` is overloaded. Kore calls it by name and cannot select the annotated overload. Rename it <!-- kore-d0205 kore-b56860448048 --> | Dale un nombre propio en el paquete. |

### Clases que Kore crea por constructor

Kore revisa la clase y su constructor primario cuando usas `@UseCase`, `@Repository`, `@KoreGuard`,
`@Single`, `@Factory` o una anotación de fuente de datos.

| Mensaje | Qué hacer |
|---|---|
| `<registration>` must be a concrete class <!-- kore-d0206 kore-97d24e4a227b --> | Declara una clase que se pueda instanciar. |
| `<registration>` cannot be generic or inner because Koin calls its constructor <!-- kore-d0207 kore-e6f9355008fa --> | Quita los parámetros de tipo o mueve la clase `inner` al nivel superior y quita `inner`. |
| `<registration>` must be public or internal because the generated Koin module instantiates it <!-- kore-d0208 kore-8606ce0d90f2 --> | Declara la clase y los tipos que la contienen como públicos o `internal`. |
| `<registration>` needs a primary constructor for Koin to instantiate it <!-- kore-d0209 kore-5d8a6f50936f --> | Declara un constructor primario. |
| The constructor of `<registration>` must be public or internal because the generated Koin module calls it <!-- kore-d0210 kore-7a9bfa5f0188 --> | Declara el constructor como público o `internal`. |

### Conflictos y duplicados

Para detectar duplicados en un módulo de Gradle, Kore compara la clase registrada y su calificador
sin tener en cuenta los argumentos de tipo. Revisa las interfaces de los repositorios y las fuentes
remotas, los ViewModels, los casos de uso, las clases de fuentes de datos, los guards de
navegación, las definiciones sin capa (incluidos sus `binds` y tipos de retorno) y los clientes HTTP.

Al compilar la app, Kore también busca duplicados entre módulos para `@HttpClientInstance`.
Si registras un `HttpClient` con `@Single` o `@Factory`, Kore solo comprueba los duplicados dentro
del módulo que lo declara, como hace con los demás registros generales.

| Mensaje | Qué hacer |
|---|---|
| `<X>` has multiple Kore registration annotations: `<annotations>` <!-- kore-d0211 kore-a4cf7d6dab86 --> | Deja una anotación de registro. |
| `<X>` has Kore's `<annotations>` and Koin Annotations' @Single, which would register it twice in Koin <!-- kore-d0212 kore-bf93a0af4b89 --> | Quita la anotación `@Single` de Koin Annotations. |
| `<X>` has Kore's `<annotations>` and Koin Annotations' @Factory, which would register it twice in Koin <!-- kore-d0213 kore-9482a4754a17 --> | Quita la anotación `@Factory` de Koin Annotations. |
| `<X>` has Kore's `<annotations>` and Koin Annotations' @KoinViewModel, which would register it twice in Koin <!-- kore-d0214 kore-4091965914b1 --> | Quita `@KoinViewModel`. Si la clase tiene `@KoreModel`, consulta el mensaje de la tabla de ViewModels. |
| `<X>` and `<other declarations>` register `<type>` (`<qualifier>`) in Koin. Only one registration would remain <!-- kore-d0215 kore-ae7e01267f12 --> | Conserva un solo registro o asigna nombres distintos si la anotación lo permite. |

`<qualifier>` vale `without a name` o `with name = "<name>"`. Las anotaciones `@Single` y `@Factory` de Koin
Annotations se identifican por su nombre calificado en `org.koin.core.annotation`.
