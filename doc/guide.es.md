# Usar Kore

[English](guide.md)

En esta guía aprenderás a crear una pantalla de notas con Kore. Partirás del contrato MVI,
definirás cómo responde el ViewModel a cada intent y crearás la interfaz con Compose. Luego configurarás
Koin, repartirás el trabajo entre las capas de dominio y de datos y conectarás una fuente de
datos remota a una API HTTP.

Para configurar Gradle, consulta [«Usarlo» en el README](../README.es.md#usarlo). En
[Pruebas unitarias, de UI y de integración](testing.es.md) encontrarás cómo probar la app y en
[El procesador](processor.es.md), las reglas que Kore comprueba al compilar.

El [tutorial interactivo de Kore](https://docs.keltam.com/kore/es/tutorial/) te enseña a crear una app
de tareas en 13 pasos.

## 1. El contrato

El contrato de la pantalla de notas incluye cuatro tipos. Cada uno implementa una interfaz que sirve de marcador
y no declara miembros. Si tu pantalla no envía efectos, puedes usar `UiEffect` directamente.
Si no usa subestados, puedes omitir ese tipo.

| Tipo | Marcador | Qué representa | Declaración habitual |
|---|---|---|---|
| Estado | `UiState` | Los datos que muestra la pantalla | Una `data class` inmutable con valores predeterminados |
| Intent | `UiIntent` | Una acción del usuario o una petición de la pantalla | Una `sealed interface` con un `data object` o una `data class` por caso |
| Efecto | `UiEffect` | Una petición puntual del ViewModel a la interfaz, como mover el foco | Una `sealed interface` |
| Subestado | `UiSubstate` | Un diálogo, una hoja inferior, un snackbar o un aviso que la pantalla puede mostrar y cerrar | Una `sealed interface` con un tipo por elemento |

```kotlin
data class NotesUiState(
    val notes: ResourceState<List<Note>> = noneResource(),
    val draft: String = "",
) : UiState

sealed interface NotesUiIntent : UiIntent {
    data object Initialization : NotesUiIntent
    data object Reload : NotesUiIntent
    data class UpdateDraft(val text: String) : NotesUiIntent
    @Description(value = "Add the draft to the list of notes")
    data object Add : NotesUiIntent
    data class ConfirmDelete(val note: Note) : NotesUiIntent
    data object OpenAbout : NotesUiIntent
}

sealed interface NotesUiEffect : UiEffect

sealed interface NotesUiSubstate : UiSubstate {
    data class ConfirmDelete(val note: Note) : NotesUiSubstate
}
```

Usa `@Description` de `com.keltam.kore` para documentar las clases de los intents, las rutas de
las pantallas y sus propiedades en la especificación de Kore.

- **Calcula los valores derivados cuando los necesites.** Si un valor depende de otros campos,
  defínelo como una propiedad calculada de `UiState`. Así, en la demo de escritorio, `visibleNotes`
  siempre refleja la lista de notas y el filtro aplicado.
- **Define un intent por gesto.** Elige un nombre que describa lo que ocurrió o lo que quiere
  hacer el usuario (`UpdateDraft`, `Add`). La pantalla envía el intent y el ViewModel decide cómo atenderlo.
- **Usa subestados para el contenido que debe permanecer visible.** Kore entrega cada efecto una
  sola vez a un único colector. El manejador procesa los efectos uno a uno, en el orden de envío.
  Con un subestado puedes cerrar o reemplazar un diálogo y mantenerlo abierto cuando Compose
  recompone la pantalla.
- **Representa la carga de datos con `ResourceState`.** Sus cinco estados son `None`, `Loading`,
  `Success`, `Error` y `LoadMore`. Al recargar, `toLoadMoreOrLoading()` devuelve `LoadMore` si hay
  datos que puedas seguir mostrando y `Loading` en caso contrario. Con `transform { }` puedes
  transformar los datos sin cambiar el estado del recurso.

## 2. El ViewModel

Crea una clase que extienda `KoreViewModel<S, I, E>`, anótala con `@KoreModel` y define una
`@Action` para cada intent. Kore genera la función de despacho en el paquete del ViewModel y el
registro de Koin en `com.keltam.kore.generated`. El nombre de la función sigue el patrón
`dispatch<ViewModel>Intent`. En este ejemplo,
`dispatchNotesViewModelIntent` usa un `when` para llamar a la acción que corresponde al intent.

```kotlin
@KoreModel
class NotesViewModel(
    savedStateHandle: SavedStateHandle,
    private val addNote: AddNoteUC,
    private val repository: NotesRepository,
) : KoreViewModel<NotesUiState, NotesUiIntent, NotesUiEffect>(
    savedStateHandle = savedStateHandle,
    defaultUiState = { NotesUiState() },
) {
    @Action(NotesUiIntent.Initialization::class, NotesUiIntent.Reload::class)
    suspend fun load() { … }

    @Action(NotesUiIntent.UpdateDraft::class)
    fun updateDraft(intent: NotesUiIntent.UpdateDraft) {
        setUiState { copy(draft = intent.text) }
    }

    @Action(NotesUiIntent.Add::class)
    suspend fun add() {
        val text = uiState.draft
        if (text.isBlank()) {
            return
        }
        if (addNote(text = text) is Output.Success) {
            setUiState { if (draft == text) copy(draft = "") else this }
            NotesUiIntent.Reload.exec()
        }
    }

    @Action(NotesUiIntent.ConfirmDelete::class)
    suspend fun confirmDelete(intent: NotesUiIntent.ConfirmDelete) { … }

    @Action(NotesUiIntent.OpenAbout::class, navigatesTo = [AboutRoute::class])
    fun openAbout(nav: Navigator) {
        nav.navigate(route = AboutRoute)
    }
}
```

- **Koin resuelve las dependencias del constructor.** El código que genera Kore usa `get()` para
  las dependencias obligatorias, incluido `SavedStateHandle`, y `getOrNull()` para las que admiten
  `null`. Para indicar un calificador, usa `@Named(value = "x")` de Kore. Si un parámetro tiene
  un valor predeterminado, Kore lo omite para que Kotlin use ese valor. En las pruebas puedes
  pasarle otro. Dentro de `defaultUiState`, usa el receptor `SavedStateHandle` para leer los
  argumentos de navegación y crear el estado inicial.
- **Declara cada `@Action` como una función pública del ViewModel.** Puede ser `suspend` y recibir
  el intent, un `Navigator` que no admita `null`, ambos en ese orden o ninguno. No puede ser
  genérica ni de extensión, ni recibir parámetros de contexto. Si atiende varios intents, indícalos
  en `@Action` y usa un supertipo común si la función recibe el intent. Un tipo `sealed` intermedio
  cubre todos sus subtipos. Kore comprueba que a cada intent concreto le corresponda una sola
  acción y que todas las acciones puedan ejecutarse.
- **Lee el estado con `uiState` y actualízalo con `setUiState { copy(…) }`.** Kore puede ejecutar
  el reductor varias veces. Mantenlo puro y espera a que terminen las operaciones que puedan
  suspenderse antes de llamarlo.
- **Usa `isLoading = true` para indicar que la pantalla está cargando datos.** La interfaz lee
  `isLoading()` y decide cómo mostrar el indicador de carga.
- **Envía un efecto con `effect.send()` o pon otro intent en la cola con `intent.exec()`.**
  En el ejemplo, `NotesUiIntent.Reload.exec()` recarga la lista después de guardar una nota.
- **Abre un subestado con `value.enable()`.** Para que se cierre solo, usa
  `value.enable(duration = 2.seconds)`. Si hay un subestado del mismo tipo abierto, `enable()`
  sin argumentos conserva su valor. Usa `value.enableOrReplace()` para reemplazarlo sin cerrarlo
  y `disableUiSubstate<T>()` para cerrarlo. Si el subestado solo depende del estado de la interfaz,
  declara `deriveUiSubstate(kClass = T::class) { state -> … }` una vez en `init`. Kore evalúa la
  función de inmediato y cada vez que cambia el estado. Devuelve un valor para mostrar el
  subestado o `null` para cerrarlo.
- **Los intents empiezan en orden y pueden ejecutarse a la vez.** Kore inicia una corrutina por
  intent e informa a `UncaughtIntentErrors` de los errores que la acción no maneja. Solo omite
  una `CancellationException` si la propia corrutina ya está cancelada.
  Consulta [«Usarlo» en el README](../README.es.md#usarlo).

La demo de escritorio usa otras dos herramientas de `kore`.

- **Avisa a otras pantallas con `AppSignal`.** En el ViewModel que recibe la señal, llama a
  `onSignal(key = KEY) { … }`. Para enviarla, usa `AppSignal.send(key = KEY)` y agrega `data` si
  quieres incluir un dato. Solo la reciben quienes escuchan en ese momento. Cuando la pantalla
  «About» restablece las notas, el ViewModel de la pantalla de notas sigue activo en la pila de
  navegación y recarga la lista.
- **Espera a que el usuario deje de escribir para buscar.** Declara
  `private val applyFilter = singleJobHandler()` en el ViewModel. Cada llamada a `applyFilter { … }`
  cancela el trabajo anterior y espera 350 ms para ejecutar el bloque. Ajusta ese intervalo con `debounce`.

## 3. La pantalla

Declara una función `@Composable` de nivel superior con el nombre `<X>Screen`, también para
diálogos y hojas inferiores. Debe ser pública o `internal`, sin sobrecargas en el paquete,
receptor ni parámetros de tipo. Por cada `@KoreScreen`, KSP busca en el mismo paquete una clase
`<X>ViewModel` con `@KoreModel`. Dentro de la pantalla, usa `Stateful<XViewModel> { … }`.
El host crea el ViewModel de la entrada de la pila cuando los guards autorizan la navegación.
La pantalla no admite parámetros de tipo `KoreViewModel` ni de sus subtipos. Sus parámetros
deben tener un valor predeterminado. Ni `@KoreScreen` ni `@KoreShell` admiten parámetros de contexto.

`Stateful` reutiliza el ViewModel de la entrada si coinciden el `ViewModelStoreOwner` y el tipo
exacto del ViewModel. En caso contrario, le pide a Koin una instancia del tipo indicado.

```kotlin
@KoreScreen(route = NotesRoute::class, deepLink = "notes")
@Composable
fun NotesScreen() = Stateful<NotesViewModel> {
    val state by uiState()
    val loading by isLoading()

    OnInit { execUiIntent(intent = NotesUiIntent.Initialization) }
    Button(onClick = { execUiIntent(intent = NotesUiIntent.OpenAbout) }) {
        Text(text = "About")
    }

    DialogUiSubstate<NotesUiSubstate.ConfirmDelete> { confirm ->
        ConfirmDeleteDialog(
            note = confirm.note,
            onConfirm = { execUiIntent(intent = NotesUiIntent.ConfirmDelete(note = confirm.note)) },
            onCancel = ::dismiss,
        )
    }

    NotesContent(state = state, loading = loading, onAdd = { execUiIntent(intent = NotesUiIntent.Add) })
}
```

- **Envía el intent de inicialización en `OnInit { }`.** Cuando el bloque termina, Kore marca
  el ViewModel como inicializado y omite el bloque en las siguientes visitas. Si la pantalla
  sale de la composición sin que termine el bloque, Kore vuelve a intentarlo en la siguiente
  visita. Tanto la marca como el estado viven en memoria. Si el sistema vuelve a crear el proceso,
  la inicialización se repite.
- **Atiende los efectos en `OnUiEffect { }`.** Úsalo para mover el foco o abrir algo fuera de la
  app. El bloque recibe los efectos uno por uno, en orden. Kore guarda hasta 64 efectos pendientes.
  Si se llena la cola, descarta los que llegan y avisa a `UncaughtIntentErrors`.
- **Elige cómo mostrar cada subestado.** `DialogUiSubstate`, `BottomSheetUiSubstate` y
  `FlexModalUiSubstate` muestran el contenido mientras el subestado esté activo. El último usa
  un diálogo en ventanas anchas y una hoja inferior en ventanas estrechas. Llama a `dismiss()`
  para cerrarlo. Para mostrar contenido dentro de la pantalla, usa `UiSubstateIsEnabled<T> { }`.
  Para poner los snackbars en cola, coloca `SnackbarHostUiSubstate` en el parámetro `snackbarHost`
  de un `Scaffold`. Tu app define el tema y el contenido.
- **Define los subestados globales una sola vez** en la raíz con
  `GlobalUiSubstate(substates = { … }) { … }`. Cada `Stateful` los muestra con su propio ViewModel.
  Ese ViewModel los activa como cualquier otro subestado, por ejemplo con
  `ErrorNotice(message = message).enable()`.
- **Crea una vista previa sin ViewModel ni Koin.** Usa
  `ScreenPreview(uiState = uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen() }`.
  `Stateful` usa el estado y las acciones que simules para cada intent. La vista previa omite
  `OnInit` y no envía efectos a `OnUiEffect`.

### Navegación

Declara las rutas serializables en `navigation/routes`, vincula cada ruta con su composable
mediante `@KoreScreen` y coloca `KoreNavHost` en la raíz de la app. El host administra la pila de
navegación y proporciona el ViewModel de cada destino. Anota `AboutViewModel` con `@KoreModel`,
igual que `NotesViewModel`.

Cuando el usuario pulsa «About», la pantalla envía `NotesUiIntent.OpenAbout`. La acción declara
`AboutRoute` en `navigatesTo` y llama a `nav.navigate(route = AboutRoute)` para abrir esa ruta.

En el patrón del enlace profundo, incluye un marcador `{field}` por cada argumento obligatorio.
Los opcionales pueden ir como parámetros de consulta. Si coinciden varios patrones, Kore compara
los segmentos de izquierda a derecha. En la primera posición donde un patrón tiene un literal y
otro un marcador, gana el literal. `KoreDestinationRegistry.urlFor` devuelve una URL solo si lleva
a la misma ruta con los mismos argumentos. En caso contrario, devuelve `null`.

```kotlin
@Serializable
@Description(value = "View and edit notes")
data object NotesRoute

@Serializable
@Description(value = "Show information about the app")
data object AboutRoute

@KoreScreen(route = AboutRoute::class, deepLink = "notes/about")
@Composable
fun AboutScreen() = Stateful<AboutViewModel> {
    Text(text = "About Notes")
}

@Composable
fun App() {
    KoreNavHost(start = NotesRoute)
}
```

En un grafo puedes definir la estructura compartida, las transiciones, los hosts y los guards
de sus destinos. Consulta la [guía de navegación](https://docs.keltam.com/kore/es/guides/navigation/)
para configurar el host y [Navegación avanzada](https://docs.keltam.com/kore/es/guides/advanced-navigation/)
para configurar el grafo.

### Deep links y herramientas de desarrollo

En cada `@KoreScreen` de tipo `DestinationKind.Screen`, asigna a `deepLink` un patrón o
`KoreScreen.NO_LINK`. En la ruta de la URL, usa el nombre serial de cada campo obligatorio,
como en `notes/{id}`. Son obligatorios los campos sin valor predeterminado y los que llevan
`@Required`, aunque tengan un valor predeterminado. Los campos opcionales que no incluyas
en la ruta pueden ir como parámetros de consulta.

Para abrir un enlace desde la app, llama a `KoreNavigation.open(url = url)` en una corrutina.
Kore valida los argumentos y ejecuta los guards del destino. Si la plataforma te entrega una URL,
usa `KoreDeepLinks.open(url = url)` para ponerla en la cola del host principal. En la web, ese host
lee la URL de inicio. La [guía de enlaces profundos](../site/src/content/docs/es/guides/deep-links.md)
explica cómo recibir enlaces en las cuatro plataformas y cómo configurar `kore.json`.

Con `kore docs` generas documentación a partir de la especificación de Kore. Para comparar el
resultado con los archivos del proyecto sin modificarlos, ejecuta `kore docs --check`.

El ejemplo de notas envía los intents como objetos de Kotlin. Para despacharlos por tipo y JSON, aplica
`org.jetbrains.kotlin.plugin.serialization` y agrega `kotlinx-serialization-json` al módulo.
Anota con `@Serializable` la interfaz sellada de los intents y cada variante concreta. Asegúrate
de que sus campos también se puedan serializar, incluido `note` en `ConfirmDelete`.

El [driver](../site/src/content/docs/es/guides/driver.md) permite inspeccionar y controlar la app
desde su propio proceso. El [servidor MCP de desarrollo](../site/src/content/docs/es/guides/mcp.md)
expone la especificación y puede conectarse a una app depurable. El
[agente embebido](../site/src/content/docs/es/guides/agent.md) comprueba los permisos antes de
llamar a cada herramienta del driver.

## 4. El registro en Koin

Aplica el complemento de Gradle `com.keltam.kore` en cada módulo que defina ViewModels, casos de
uso, repositorios, fuentes de datos o definiciones sin capa. El complemento configura el procesador
de símbolos. En el módulo de la app, agrega `kore { app() }`.

El complemento escribe las dos sobrecargas de `startKore` en `KoreStart.kt`. En Kotlin Multiplatform
y Android puedes importar `startKore` después de sincronizar el proyecto con Gradle. En la JVM,
el IDE debe ejecutar `prepareKotlinIdeaImport`. Si omite esa tarea, ejecuta `generateKoreStart`.
KSP genera `koreModules` al compilar. Por eso, hasta la primera compilación, el IDE puede reconocer
`startKore` y a la vez marcar `koreModules` como referencia sin resolver en `KoreStart.kt`.

Si solo necesitas cargar los módulos que genera Kore, llama a `startKore()`. En Java, usa
`KoreStartKt.startKore()`. Usa la misma llamada en Swift si importas un framework de Kotlin/Native
con el puente de Objective-C.

```kotlin
fun main() {
    startKore()
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

En `startKore { … }` puedes configurar el registro de mensajes de Koin, `allowOverride`,
`androidContext` y las propiedades. Koin aplica esa configuración y carga los módulos que
indiques en el bloque antes de cargar `koreModules`. Si un módulo adicional y Kore registran
la misma clave, por defecto prevalece la definición de Kore. Con `allowOverride(false)`,
el conflicto impide que la app arranque.

Para reemplazar una definición de Kore, permite las sobrescrituras y llama a `loadKoinModules(…)`
después de `startKore()`. Si inicias Koin manualmente con `startKoin`, carga el reemplazo al final.

### Android

Llama a `startKore()` en `Application.onCreate`. Para pasarle el contexto de Android, agrega
`io.insert-koin:koin-android` y usa `androidContext`.

```kotlin
import android.app.Application
import com.example.notes.startKore
import org.koin.android.ext.koin.androidContext

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        startKore { androidContext(androidContext = this@App) }
    }
}
```

Si el módulo de inicio de Android está separado de la app compartida y usa
`kore { androidHost("com.example.notes") }`, importa `startKore` desde el `namespace` de ese
módulo. La función llama a `startKore` de la app compartida. Con `kore.mcp=true`, también inicia
el puente en las variantes depurables cuyo tipo de compilación sea distinto de `release`.
Consulta la [guía de MCP](../site/src/content/docs/es/guides/mcp.md).

### Proyectos multimódulo

1. Aplica `id("com.keltam.kore")` en cada módulo de funcionalidad, en los módulos compartidos
   que tengan registros y en la app. Declara las dependencias de Gradle como de costumbre.
   Kore usa la ruta de Gradle como identificador del módulo.
2. Identifica la app con `kore { app() }`. Kore reconoce la ruta `:apps:<name>` y también
   identifica la app por `application` o `com.android.application` si el módulo no tiene una capa asignada.
3. Si usas fuentes de datos remotas por HTTP, configura un cliente en el módulo de red.
   Consulta [Clientes HTTP](#6-clientes-http).
4. Importa `startKore` desde el paquete generado y llama a `startKore()`. Kore busca el nombre del
   paquete en `kore { packageName.set("com.example.notes") }`, el `namespace` de Android y el
   `group` de Gradle, en ese orden.

Cada módulo de Koin que genera el procesador incluye los módulos que encuentra en su classpath
de compilación. Por ejemplo, si dos módulos de funcionalidad dependen del módulo de red mediante
`implementation`, ambos lo incluyen. Cuando la app carga los dos, Koin carga el módulo de red
una sola vez.

La [demo de escritorio](../samples/desktop/README.es.md) usa `serverModule` para registrar un motor
HTTP simulado en memoria.

Para excluir una funcionalidad, indica su ruta de Gradle en `kore { exclude(":feature:x") }`.
El procesador busca el identificador en los metadatos de los módulos visibles en el classpath
de compilación, incluidas las dependencias indirectas. Si otro módulo que vas a cargar incluye
la funcionalidad excluida, la compilación falla. Excluye también ese módulo o vuelve a compilarlo
sin esa dependencia. La exclusión afecta al registro en Koin y a la validación de clientes HTTP
de la app. Las dependencias de Gradle permanecen en el classpath.

## 5. Las capas

Encapsula las reglas de negocio y las operaciones de varios pasos en un caso de uso.
Para una lectura o escritura sencilla, el ViewModel puede llamar directamente a la interfaz
del repositorio. En este ejemplo simplificado, `NotesViewModel` usa `AddNoteUC` para agregar
notas y `NotesRepository` para leerlas y eliminarlas. Los fragmentos que siguen muestran cómo
agregar una nota.

Kore comprueba las declaraciones, los nombres y las dependencias entre proyectos que tienen
una capa asignada. Coloca el tema y los componentes compartidos en [`design`](#el-design-system).

### El dominio

Anota cada caso de uso con `@UseCase`. Kore lo registra en Koin con `factory { }`, que crea una
instancia por petición. Aquí `AddNoteUC` quita los espacios al inicio y al final del texto y lo
pasa al repositorio. De los dos tipos que recibe `Output`, solo `AddNoteResult` puede estar en
el paquete de `AddNoteUC`. Declara `NotesError` en otro paquete, como `domain.error`.

```kotlin
import com.keltam.kore.output.Output
import com.keltam.kore.output.map

@UseCase
class AddNoteUC(private val repository: NotesRepository) {
    suspend operator fun invoke(text: String): Output<AddNoteResult, NotesError> =
        repository.add(text = text.trim()).map { AddNoteResult(note = it) }
}

data class AddNoteResult(val note: Note)
```

- **Usa el nombre `<Base>UC`**, por ejemplo `AddNoteUC`. Declara un solo `operator fun invoke`
  público, que puede ser `suspend`. Mantén privadas las demás funciones y propiedades, salvo
  las que sobrescriban un miembro. Puedes declarar tipos anidados.
- **Usa la misma base para los tipos propios de `invoke`.** Como máximo, un parámetro puede tener
  un tipo del mismo paquete que el caso de uso. Llámalo `<Base>Params`. Kore comprueba el tipo
  del parámetro sin examinar sus argumentos de tipo. En el retorno, en cambio, también revisa
  los argumentos de tipos genéricos como `Output`, `Result` o `Flow`. Todo tipo del mismo paquete
  debe llamarse `<Base>Result`. En ambos casos, Kore omite los tipos anidados en el caso de uso
  y los de otros paquetes.

### Los datos

Anota la implementación de la capa de datos con `@Repository`. La clase `<Base>RepositoryImpl`
debe implementar directamente una única interfaz llamada `<Base>Repository`. Puede implementar
otras interfaces y la del repositorio puede estar en otro módulo de Gradle.

Kore registra una fábrica en Koin para la interfaz del dominio. Si al menos una función usa
una cola, Kore genera una clase que envuelve la implementación, como en el siguiente ejemplo.
Si ninguna usa una cola, la fábrica devuelve la implementación directamente.
Consulta las [reglas de las colas](processor.es.md#las-colas-de-los-repositorios).

```kotlin
factory<NotesRepository> { NotesRepositoryQueued(NotesRepositoryImpl(remote = get()), get()) }
```

```kotlin
// En dominio
enum class NotesError { Unavailable }
interface NotesRepository {
    suspend fun add(text: String): Output<Note, NotesError>
}

// En datos
@Repository
class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun add(text: String): Output<Note, NotesError> =
        remote.add(note = NewNoteDto(text = text)).mapFailure { NotesError.Unavailable }
}
```

Marca cada fuente de datos con una sola anotación, como `@RemoteDS` para una fuente remota o
`@LocalDS` para una local. El nombre de la fuente debe terminar con el de la anotación, como
en `NotesRemoteDS`. Con `kore { networking() }` puedes definir el contrato HTTP en una interfaz.

```kotlin
@RemoteDS(client = "notes")
interface NotesRemoteDS {
    @Post(path = "notes")
    suspend fun add(
        @Body
        note: NewNoteDto,
    ): NetworkOutput<Note>
}

@Serializable
data class NewNoteDto(val text: String)

@Serializable
data class NoteDto(val id: Int, val text: String)

@DtoMapper
fun NoteDto.toNote(): Note = Note(id = id, text = text)
```

Kore genera la implementación de `NotesRemoteDS` y registra en Koin una fábrica para la interfaz.
El código generado envía `NewNoteDto` en el cuerpo de la petición y llama a `NoteDto.toNote()`
para convertir la respuesta en un modelo de dominio. El repositorio usa `mapFailure` de
`com.keltam.kore.output` para convertir `NetworkError` en `NotesError` y conserva la nota
si la operación tiene éxito.

Si usas `@RemoteDS(client = "notes")`, asegúrate de que la app cargue un módulo que declare
`@HttpClientInstance(name = "notes")`. Si omites `client`, Kore busca un `@HttpClientInstance`
sin nombre. Consulta las [reglas de las fuentes remotas HTTP](processor.es.md#fuentes-remotas-http).

Para trabajar con una conexión WebSocket o un SDK, crea una clase con `@RemoteDS` y pásale las
dependencias en el constructor. Kore registra en Koin una fábrica para esa clase.

Para definir tu propio tipo de fuente de datos, crea una anotación cuyo nombre termine en `DS`
y márcala con `@DataSource`. Por ejemplo, declara `@DataSource annotation class MemoryDS` y anota
`AppMemoryDS` con `@MemoryDS`, como en [`fixtures/`](../fixtures/README.md). Puedes declarar la
anotación en otro módulo de Gradle.

Usa clases concretas para los casos de uso, las implementaciones de repositorios y las fuentes
de datos que escribas como clases. Tanto la clase como su constructor primario deben ser públicos
o `internal`. La clase no puede ser `inner` ni tener parámetros de tipo.

Por defecto, Kore pone en cola las llamadas a funciones `suspend` del contrato del repositorio.
Las funciones sin `suspend` y las que devuelven `Flow` o un subtipo se ejecutan directamente.
La clave predeterminada de la cola incluye el nombre calificado de la interfaz, el nombre de la
función, los tipos de sus parámetros y los límites de sus parámetros genéricos.

Configura las colas en la implementación con `@Repository`. Solo las funciones que usan una cola
admiten `@QueueKey` en sus parámetros y `@SharedQueue` en la función. Para ejecutar una función
directamente, anota su implementación con `@Concurrent`. Si lo haces en la clase, todas las
funciones se ejecutan sin pasar por la cola. El procesador rechaza `@Concurrent` en una función
que se ejecuta directamente por su firma o por la anotación de la clase.
Consulta [Coordinación](../site/src/content/docs/es/guides/coordination.mdx) y
[Resultado](../site/src/content/docs/es/guides/result.mdx).

### Lo que se inyecta sin capa

- **`@Single`** crea una instancia la primera vez que la pides y la comparte en las demás
  peticiones. Úsala para una caché o una sesión.
- **`@Factory`** crea una instancia distinta cada vez que la pides.
- **`@Named(value = "x")`** indica que un parámetro necesita el registro con el calificador `"x"`.
  Usa `@Single(name = "x")` o `@Factory(name = "x")` para distinguir registros del mismo tipo.
  Una cadena vacía indica que no hay calificador. Kore rechaza los nombres que solo contienen
  espacios en blanco, tanto al registrar la dependencia como al inyectarla.

Aplica `@Single` o `@Factory` a una clase que cumpla las reglas del constructor o a una función
de nivel superior pública o `internal`. En una clase, usa `binds` para registrar la misma
definición también con los tipos de sus superclases o interfaces.

La función debe tener un nombre único en su paquete. No se admiten funciones genéricas,
de extensión, con parámetros de contexto ni con el modificador `suspend`. Kore registra la
función por su tipo de retorno, que Kotlin puede inferir. El tipo no debe admitir `null` ni
ser `Unit` o `Nothing`. Usa una sola anotación de registro por declaración. Todas estas
anotaciones están en `com.keltam.kore`.

### El design system

Coloca el tema y los componentes compartidos en `:core:design`. Si usas otra ruta, incluye el
proyecto en `settings.gradle.kts`, aplica el complemento de Kore y declara `kore { design() }` o
`kore { layer(KoreLayer.Design) }` en el módulo.

Kore identifica los módulos `design` cuando Gradle evalúa cada proyecto. Si usas la configuración
bajo demanda y Gradle puede omitir el tuyo, agrega `kore.designModules=:brand:theme` al archivo
`gradle.properties` de la raíz. Separa las rutas con comas si hay varias. Kore asigna la capa
`design` a cada módulo de la lista, salvo que su script de compilación indique otra capa.

Los módulos de `ui`, `app` y `navigation` pueden depender de `design`. Los de `domain`, `data`,
`fixture` y `core` no pueden hacerlo. Un módulo `design` puede depender de `core`, de otros
módulos `design` y de proyectos sin capa, como una lista de materiales (BOM).

- **Tema.** Define los colores, la tipografía, las formas y los valores de opacidad en `design`.
  Crea un composable `<Prefix>Theme(dark = …) { }` y un objeto del mismo nombre. Las pantallas
  consultan `.colors`, `.typography`, `.shapes` e `.isDark` en ese objeto. En el composable,
  asigna los roles a `ColorScheme`, `Typography` y `Shapes` de Material para que sus componentes
  hereden el tema. Anota el composable con `@KoreTheme` de `com.keltam.kore`. Usa una función
  pública de nivel superior con nombre único en su paquete, sin receptor, parámetros de tipo
  ni parámetros de contexto. Deja `content: @Composable () -> Unit` como último parámetro y
  asigna valores predeterminados a los demás.

  `kore init` usa `MaterialTheme` en la raíz de la app. Reemplázalo por tu tema en `App.kt`.
  El comando `kore new screen` busca una única declaración con `@KoreTheme` en los archivos
  de `commonMain` del proyecto y la usa en las vistas previas que genera.
- **Colores.** Nombra cada color según su función. Usa `background` y `surface` para los fondos,
  `textPrimary` y `textSecondary` para el texto, y `outline` y `divider` para los bordes.
  Reserva `brand` para los rellenos, `accent` para el texto, los iconos y los controles, y
  `accentContainer` para un fondo tenue. Para cada estado (`success`, `warning`, `danger`, `info`),
  define `<status>` para el relleno, `<status>Text` para el texto con un contraste mínimo de
  4.5:1, `<status>Container` para el fondo tenue y `on<Status>` para el contenido sobre el relleno.
  Siempre que coloques contenido sobre un relleno, usa el rol `on…` correspondiente.
- **Tipografía, formas y opacidad.** Nombra los roles tipográficos de Material y de tu producto.
  Ajusta el peso de la fuente de cada rol según lo necesites. Define un radio de esquina con
  nombre para cada tipo de componente y usa valores de opacidad como `Alpha.Disabled` y `Alpha.Hover`.
- **Componentes.** Agrupa los colores de todos los estados del componente en una
  `data class <Component>Colors` con `@Immutable`. En `object <Component>Defaults`, define
  `fun colors(…): <Component>Colors` para consultar el tema. Usa el resultado como valor
  predeterminado del parámetro `colors` del componente. Define las variantes con parámetros
  como `style`, `tone` o `selected`.
- **Excepciones.** Un mapa, un código de barras, un dibujo, un color que elija el usuario o un
  recibo con letra monoespaciada pueden necesitar valores propios. Dale un nombre al elemento
  y aplica `@OutsideTheme(reason = "…")` al ámbito más reducido posible. Explica por qué el tema
  no se aplica en ese caso.

En este ejemplo abreviado, `DemoTokens` agrupa los roles de la marca y `demoTokens(dark = dark)`
elige la paleta clara u oscura. `DemoTheme` pasa esos roles a Material.

```kotlin
private val LocalDemoTokens = staticCompositionLocalOf<DemoTokens> {
    error(message = "Missing DemoTheme at the root")
}

object DemoTheme {
    val colors @Composable get() = LocalDemoTokens.current.colors
    val typography @Composable get() = LocalDemoTokens.current.typography
    val shapes @Composable get() = LocalDemoTokens.current.shapes
    val isDark @Composable get() = LocalDemoTokens.current.isDark
}

@KoreTheme
@Composable
fun DemoTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val tokens = demoTokens(dark = dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand, onPrimary = colors.onBrand,
        background = colors.background, onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(value = LocalDemoTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(bodyMedium = tokens.typography.bodyMedium),
            shapes = Shapes(small = tokens.shapes.button),
            content = content,
        )
    }
}
```

```kotlin
enum class NoticeTone { Info, Warning }

@Immutable
data class NoticeColors(val text: Color, val container: Color)

object NoticeDefaults {
    @Composable
    fun colors(tone: NoticeTone): NoticeColors = with(receiver = DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(text = infoText, container = infoContainer)
            NoticeTone.Warning -> NoticeColors(text = warningText, container = warningContainer)
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone = tone),
) {
    Surface(color = colors.container) {
        Text(text = message, color = colors.text, style = DemoTheme.typography.bodyMedium)
    }
}

@OutsideTheme(reason = "The barcode reader requires black modules on a white background.")
private val barcodeInk = Color.Black
```

#### Qué comprueba Kore

Si el proyecto incluye un módulo `design`, Kore revisa los archivos que procesa KSP. En Kotlin
Multiplatform solo revisa `commonMain`. Omite el código de los conjuntos de fuentes específicos
de cada plataforma, como `androidMain` y `desktopMain`. En `ui` y `app`, cada diagnóstico indica
el archivo y la línea donde debes usar el tema.

| Si Kore encuentra… | Usa… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` o `shapes`, incluso con alias, con el receptor entre paréntesis o dentro de `with(MaterialTheme) { … }` | El rol equivalente de `<Prefix>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` con canales numéricos o colores de Compose como `Color.White` | Un rol de `<Prefix>Theme.colors`. Kore permite `Color.Transparent` y `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefix>Theme.isDark`. |
| Argumentos `fontSize`, `lineHeight`, `fontFamily` o `letterSpacing` en llamadas que Kore reconoce como `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` o `copy` sobre un estilo o rol tipográfico de Compose | Un rol de `<Prefix>Theme.typography`. |
| `RoundedCornerShape` o `CutCornerShape` con medidas que no vienen del tema | Una forma de `<Prefix>Theme.shapes`. Kore permite `CircleShape` y las formas que construyas solo con valores de `<Prefix>Theme.shapes`. |
| `copy(alpha = …)` con un literal numérico en un `Color` o un rol de color del tema | Un valor de opacidad con nombre en `Alpha`. |

En `ui` y `app`, Kore omite los comentarios, el texto de las cadenas, los archivos generados en
el directorio de compilación, las funciones de vista previa y las clases que implementan
`PreviewParameterProvider` de forma directa o indirecta. Sí revisa el código de las interpolaciones
`${…}`. Usa los símbolos de KSP para reconocer las anotaciones y resolver los alias de tipo.

Puedes aplicar `@OutsideTheme` a una clase, función o propiedad. Para cubrir un archivo completo,
usa `@file:OutsideTheme(reason = "reason")`. El motivo no puede estar vacío ni contener solo espacios.

KSP no indica a qué declaración corresponde cada expresión. Kore se guía por las importaciones,
los ámbitos y los receptores visibles. Si detecta una posible infracción pero no puede identificar
la declaración con certeza, emite un aviso incluso en modo `Strict`. El análisis solo cubre algunos
casos de receptores implícitos e inferencia de tipos de Kotlin.

Agregar o quitar una declaración en un archivo puede cambiar el significado de un nombre en otro.
Por eso, cuando estas comprobaciones están activas, el complemento de Kore desactiva el modo
incremental de KSP en los módulos que revisa para poder analizar todos los archivos de la compilación.

En `design`, si el módulo declara un composable público `<X>` y una `data class <X>Colors`,
anota la clase con `@Immutable`. En el mismo ámbito que la clase, declara `object <X>Defaults`
con una función `colors(…)` que devuelva `<X>Colors` sin admitir `null`. Entre los composables
públicos, solo `<X>` puede recibir esos colores. La regla se basa en los nombres. Por ejemplo,
`DemoTheme` puede recibir la paleta general `DemoColors` si no hay un composable público `Demo`.
En la revisión visual, comprueba los roles que elegiste, el contraste y dónde aplicaste el tema.

El procesador comprueba la firma de `@KoreTheme` independientemente de `designCheck` y permite
una sola declaración con esa anotación por módulo.

Para ajustar las comprobaciones del sistema de diseño, importa `com.keltam.kore.gradle.KoreModuleCheck`
en el script de Gradle. Por defecto, `kore { designCheck = KoreModuleCheck.Strict }` hace que la
compilación falle si Kore detecta una infracción. `KoreModuleCheck.Warn` emite avisos y
`KoreModuleCheck.Off` desactiva estas comprobaciones en el proyecto. Sin un módulo `design`,
Kore omite estas reglas.

Si el proyecto incluye `design` y el módulo de inicio de Android usa `androidHost(…)` sin KSP,
`Strict` detiene la compilación, `Warn` avisa y permite continuar, y `Off` omite la comprobación.

## 6. Clientes HTTP

Activa `kore { networking() }` en el módulo de red y en cada módulo que declare una interfaz
`@RemoteDS`. Agrega un motor de Ktor por plataforma. El ejemplo para la JVM usa
`io.ktor:ktor-client-cio`, `ktor-client-content-negotiation` y `ktor-serialization-kotlinx-json`.
Usa la misma versión de Ktor para los tres.

```kotlin
import com.keltam.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

@HttpClientInstance(name = "notes")
internal fun notesClient(): HttpClient = HttpClient(engineFactory = CIO) {
    expectSuccess = true
    defaultRequest { url(urlString = "https://notes.example/") }
    install(plugin = ContentNegotiation) { json() }
}
```

Declara `@HttpClientInstance` en una función de nivel superior pública o `internal` que devuelva
`HttpClient`. Elige un nombre único en el paquete. La función no admite receptor, parámetros de
tipo, parámetros de contexto ni el modificador `suspend`. La barra final de la URL base permite que
el cliente resuelva rutas relativas como `notes`.

El cliente y la interfaz pueden estar en módulos distintos. Al compilar la app, Kore comprueba
que cada cliente que usan las interfaces tenga un registro y que no haya nombres duplicados.
Koin comparte una instancia por nombre y otra para el cliente sin nombre. Cuando cierras
Koin, también se cierran los clientes que registraste con `@HttpClientInstance`.

En las pruebas, registra el cliente que devuelve `fakeHttpClient` con el mismo calificador que
usa la interfaz. El cliente simula el servidor y configura la conversión JSON. Así puedes
comprobar la petición y el `NetworkOutput` que devuelve la fuente de datos sin conectarte a la red.
Cierra el cliente de prueba cuando termines.

## 7. Los tests

Coloca la prueba en el mismo módulo de Gradle que el ViewModel para que pueda llamar a la función
de despacho `internal` que genera Kore. Agrega `@file:OptIn(KoreInternalApi::class)` al inicio del
archivo para usar `bindKoreIntents`.

Dentro de `runKoreTest { }`, crea el ViewModel, conecta la función de despacho y envía el intent.
Llama a `awaitIdle(owner = viewModel)` para esperar a que terminen los intents pendientes y sus
corrutinas hijas antes de comprobar el estado.

```kotlin
@Test
fun givenDraft_whenEdited_thenUpdatesState() = runKoreTest {
    val repository = mock<NotesRepository>()
    val viewModel = NotesViewModel(
        savedStateHandle = SavedStateHandle(),
        addNote = AddNoteUC(repository = repository),
        repository = repository,
    )
    viewModel.bindKoreIntents { intent ->
        dispatchNotesViewModelIntent(
            viewModel = viewModel,
            intent = intent,
        )
    }

    viewModel.execUiIntent(intent = NotesUiIntent.UpdateDraft(text = "Call Anna"))
    awaitIdle(owner = viewModel)

    assertEquals(
        expected = "Call Anna",
        actual = viewModel.uiState.draft,
    )
}
```

Consulta [Pruebas unitarias, de UI y de integración](testing.es.md) para configurar las pruebas
y comprobar los efectos, los subestados y los errores.

La demo de escritorio incluye tres grupos de pruebas. En conjunto, cubren la app con Compose,
Koin y un motor HTTP simulado.

- [`AppTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppTest.kt)
  comprueba el arranque, la gestión de notas con el driver y la navegación entre pantallas.
- [`AppChatTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppChatTest.kt)
  prueba las interacciones con el chat, la aprobación y el rechazo de cambios y los errores de carga.
- [`AppSpecTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppSpecTest.kt)
  valida los esquemas de la especificación de Kore y comprueba que los intents serializados
  actualicen el campo de texto.
