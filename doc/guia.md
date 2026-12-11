# Usar Kore

Esta guía arma una pantalla con Kore de punta a punta: el contrato MVI, el ViewModel, la pantalla de Compose, el
registro en Koin, las capas y las fuentes remotas HTTP. La configuración de Gradle está en
[«Usarlo» del README](../README.md#usarlo), los tests en [Testear un ViewModel](testear.md) y las reglas
que el procesador comprueba al compilar en [El procesador](procesador.md).

El [tutorial interactivo de Kore](https://gucodero.github.io/kore/tutorial/) construye una app de tareas en 13 pasos.

## 1. El contrato

Cada pantalla declara cuatro tipos. Kore los reconoce por sus marcadores, que no tienen miembros:

| Tipo | Marcador | Qué es | Va en |
|---|---|---|---|
| Estado | `UiState` | Todo lo que la pantalla dibuja | Una `data class` inmutable, con valores por defecto |
| Intent | `UiIntent` | Lo que el usuario hace, o lo que la pantalla pide | Una `sealed interface`, con un `data object` o una `data class` por caso |
| Efecto | `UiEffect` | Un aviso de un solo disparo del ViewModel a la UI, como pedir el foco | Una `sealed interface` |
| Substate | `UiSubstate` | Lo que se abre y se cierra encima de la pantalla: un diálogo, un bottom sheet, un snackbar, un aviso | Una `sealed interface`, con un tipo por cada cosa que se abre |

```kotlin
data class NotesUiState(
    val notes: ResourceState<List<Note>> = noneResource(),
    val draft: String = "",
) : UiState

sealed interface NotesUiIntent : UiIntent {
    data object Initialization : NotesUiIntent
    data object Reload : NotesUiIntent
    data class UpdateDraft(val text: String) : NotesUiIntent
    data object Add : NotesUiIntent
    data object OpenAbout : NotesUiIntent
}

sealed interface NotesUiEffect : UiEffect

sealed interface NotesUiSubstate : UiSubstate {
    data class ConfirmDelete(val note: Note) : NotesUiSubstate
}
```

Algunas reglas que conviene seguir desde el principio:

- **El estado no guarda lo que se deriva.** Si algo se calcula a partir de otros campos (la lista filtrada), va como
  propiedad calculada del `UiState`, no como campo: así nunca queda desfasado. En el ejemplo, `visibleNotes`.
- **Un intent por gesto, con nombre de lo que pasó o de lo que se pide** (`UpdateDraft`, `Add`), no de cómo se
  resuelve. La pantalla no decide qué hacer: lo manda y el ViewModel decide.
- **Lo que se abre y se reemplaza es un substate, no un efecto.** Un efecto se entrega una vez y en orden; un diálogo
  que se puede cerrar, reemplazar o recuperar tras recomponer es un substate.
- **Un recurso que se carga es un `ResourceState`**: `None`, `Loading`, `Success`, `Error` y `LoadMore` (recargar con
  los datos anteriores a la vista). `toLoadMoreOrLoading()` elige entre los dos al recargar, y `transform { }` cambia
  los datos sin tocar el estado de carga.

## 2. El ViewModel

Un ViewModel de Kore extiende `KoreViewModel<S, I, E>`, lleva `@KoreModel` y atiende cada intent con una función
`@Action`. Kore genera el despacho (`dispatch<ViewModel>Intent`, un `when` sobre el intent) y su registro en Koin.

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

    @Action(NotesUiIntent.OpenAbout::class, navigatesTo = [AboutRoute::class])
    fun openAbout(nav: Navigator) {
        nav.navigate(AboutRoute)
    }
}
```

- **El constructor lo llena Koin.** Cada parámetro se pide con `get()`, el `SavedStateHandle` incluido. Uno con
  `@Named("x")` de Kore se pide con ese qualifier, uno que admite null con `getOrNull()`, y uno con valor por
  defecto conserva ese valor (sirve de costura para los tests).
  `defaultUiState` recibe el `SavedStateHandle` como receptor, para armar el estado inicial con los argumentos de
  navegación.
- **Una `@Action` es pública, puede ser `suspend` y recibe el intent o nada, con un `Navigator` opcional al final.** Puede atender varios intents (entonces
  su parámetro, si lo tiene, es un supertipo común) o un sealed intermedio, que cubre a todos sus subtipos. Cada
  intent tiene exactamente una: si falta o sobra, la compilación falla.
- **`setUiState { copy(…) }` cambia el estado.** El reductor puede correr más de una vez, así que es puro y no
  suspende: lo que hay que esperar se calcula antes. `uiState` lee el estado actual.
- **`isLoading = true`** enciende la carga global de la pantalla, la que la UI lee con `isLoading()`.
- **`Efecto.send()`** envía un efecto, y **`Intent.exec()`** encola otro intent desde el ViewModel (lo usa el ejemplo
  para recargar tras reiniciar las notas).
- **Los substates** se abren con `Valor.enable()` (o `enable(duration = 2.seconds)`, que lo cierra solo), se
  reemplazan sin cerrarse con `enableOrReplace()` y se cierran con `disableUiSubstate<T>()`. Un substate que solo
  refleja el estado se declara una vez en el `init` con `deriveUiSubstate(T::class) { state -> … }`: está abierto
  mientras la función devuelve un valor.
- **Los intents empiezan en orden y pueden ejecutarse a la vez.** Kore lanza una corrutina por intent. Un error
  que se escapa de una `@Action` va a `UncaughtIntentErrors` (ver [«Usarlo» en el README](../README.md#usarlo)).

Para dos casos especiales, `kore` trae dos ayudas más:

- **`AppSignal`**, para avisar algo entre pantallas que no se conocen: `AppSignal.send(KEY)` (o con un dato) y, en el
  ViewModel que escucha, `onSignal(KEY) { … }`. Es una difusión: llega a quien escucha en ese momento, y nadie más.
  En el ejemplo, la pantalla «Acerca de» reinicia las notas y la de notas, que sigue viva detrás, recarga.
- **`singleJobHandler()`**, para un trabajo que se reemplaza en cada llamada, con debounce: una búsqueda mientras se
  escribe. `applyFilter { … }` cancela la llamada anterior y corre la última a los 350 ms (se cambia con
  `debounce`).

## 3. La pantalla

`kore-compose` une la pantalla con su ViewModel. El host resuelve el ViewModel de la entrada y la pantalla
lo pasa a `Stateful` mediante `handlerFactory`. Dentro están los interactores.

```kotlin
@KoreScreen(route = NotesRoute::class, deepLink = "notes", description = "Consulta y edita las notas.")
@Composable
fun NotesScreen(viewModel: NotesViewModel) = NotesBody { viewModel }

@Composable
private fun NotesBody(viewModel: @Composable () -> NotesViewModel) = Stateful(handlerFactory = viewModel) {
    val state by uiState()
    val loading by isLoading()

    OnInit { execUiIntent(NotesUiIntent.Initialization) }
    Button(onClick = { execUiIntent(NotesUiIntent.OpenAbout) }) {
        Text("Acerca de")
    }

    DialogUiSubstate<NotesUiSubstate.ConfirmDelete> { confirm ->
        ConfirmDeleteDialog(
            note = confirm.note,
            onConfirm = { execUiIntent(NotesUiIntent.ConfirmDelete(confirm.note)) },
            onCancel = ::dismiss,
        )
    }

    NotesContent(state, loading, onAdd = { execUiIntent(NotesUiIntent.Add(state.draft)) })
}
```

- **`OnInit { }`** corre una vez por ViewModel: ahí va el intent de inicialización. Tras recrear el proceso vuelve a
  correr, porque la marca vive en memoria igual que el estado.
- **`OnUiEffect { }`** recibe los efectos de a uno y en orden. La pantalla puede usarlo para pedir el foco o abrir
  algo fuera de la app.
- **Cada substate tiene su componente.** `DialogUiSubstate`, `BottomSheetUiSubstate` y `FlexModalUiSubstate` (diálogo
  en una ventana ancha y bottom sheet en una angosta) abren su contenido mientras el substate está habilitado, y
  `dismiss()` lo cierra. `SnackbarHostUiSubstate` va en el `snackbarHost` del `Scaffold` y encola los snackbars.
  `UiSubstateIsEnabled<T> { }` dibuja algo en línea mientras el substate esté abierto. Kore no trae tema ni
  componentes visuales: el contenido lo pone la app.
- **Los substates globales** se dibujan una sola vez, en la raíz: `GlobalUiSubstate(substates = { … }) { … }`. Cada
  ViewModel los habilita sobre sí mismo, como cualquier otro (`ErrorNotice(mensaje).enable()`), y cada `Stateful` los
  dibuja con el suyo.
- **Las previews** dibujan la pantalla sin ViewModel ni Koin con
  `ScreenPreview(uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesBody { error("Solo para el destino") } }`.
  En la preview, `Stateful` usa el estado y los handlers simulados sin ejecutar la lambda del ViewModel.

### Navegación

Declara las rutas serializables en `navigation/routes`, conecta cada composable con
`@KoreScreen` y monta el host en la raíz de la app. El botón «Acerca de» envía
`NotesUiIntent.OpenAbout`. La acción abre `AboutRoute` con el `Navigator` y declara
esa ruta en `navigatesTo`. El host mantiene la pila y provee el ViewModel de cada destino. Declara `AboutViewModel`
con `@KoreModel`, igual que el ViewModel de Notas.

Para enlazar una pantalla, incluye en el camino cada argumento de ruta sin valor por defecto
como `{campo}`. Los campos con valor por defecto pueden ir en la query. Si coinciden varios
patrones, el literal gana en el primer segmento que difiere entre literal y marcador.
`urlFor` publica el enlace cuando este vuelve a la misma ruta con los mismos argumentos.

```kotlin
@Serializable
data object NotesRoute

@Serializable
data object AboutRoute

@KoreScreen(route = AboutRoute::class, deepLink = "notes/about", description = "Muestra información sobre la app.")
@Composable
fun AboutScreen(viewModel: AboutViewModel) = Stateful(handlerFactory = { viewModel }) {
    Text("Acerca de Notas")
}

@Composable
fun App() {
    KoreNavHost(start = NotesRoute)
}
```

Los grafos comparten Shell, transiciones, hosts y guards. Consulta la
[guía de Navegación](https://gucodero.github.io/kore/guias/navegacion/) para montar el host
y [Navegación avanzada](https://gucodero.github.io/kore/guias/navegacion-avanzada/) para
configurar el grafo.

### Deep links y herramientas de desarrollo

Cada `@KoreScreen` de tipo `Screen` declara un patrón `deepLink` o `KoreScreen.NO_LINK`.
Los argumentos de ruta sin valor por defecto van en el camino usando su nombre serial,
como `notes/{id}`. Los argumentos con valor por defecto que queden fuera del camino
pueden ir en la query. Desde la app, `KoreNavigation.open(url)` valida la ruta y ejecuta sus guards.
Para entregar una URL de la plataforma, usa `KoreDeepLinks.open(url)`. En Web el host
principal lee la URL de arranque. La [guía de Deep links](../site/src/content/docs/guias/deep-links.md)
muestra las entradas de las cuatro plataformas y la configuración en `kore.json`.

`kore docs` genera documentación desde el spec y `kore docs --check` comprueba la salida.
El [driver](../site/src/content/docs/guias/driver.md) permite consultar u operar la app en
proceso. El [MCP de desarrollo](../site/src/content/docs/guias/mcp.md) expone el spec y
puede conectar una app depurable. El [agente embebido](../site/src/content/docs/guias/agente.md)
usa herramientas del driver con una política de permisos.

## 4. El registro en Koin

El plugin de Kore configura el procesador. Aplica `com.gucodero.kore` en los módulos que aporten ViewModels,
casos de uso, repositorios, fuentes de datos o definiciones sin capa. En la app, usa `kore { app() }`.
El plugin escribe las dos sobrecargas de `startKore` en `KoreStart.kt` y KSP genera `koreModules` al compilar.
Puedes importar `startKore` desde la sincronización en multiplataforma y Android. En JVM, esto depende de que el
IDE ejecute `prepareKotlinIdeaImport`. Ejecuta `generateKoreStart` si el IDE omite esa tarea.
Antes de la primera compilación, el IDE puede marcar `koreModules` dentro de `KoreStart.kt` y aun así resolver tu llamada.

En Java y en Swift al importar un framework Kotlin/Native con el puente Objective-C, usa `KoreStartKt.startKore()`.
Llama a la sobrecarga sin argumentos si solo necesitas los módulos generados.

```kotlin
fun main() {
    startKore()
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

`startKore { … }` aplica la configuración de Koin (logger, `allowOverride`, `androidContext` y propiedades)
antes de cargar `koreModules`. Los módulos adicionales del bloque también se cargan primero. Si un módulo
adicional y Kore registran la misma clave, gana la definición de Kore con la política predeterminada y el
arranque falla con `allowOverride(false)`. Para reemplazar una definición de Kore, llama a
`loadKoinModules(…)` después de `startKore()` o arranca manualmente con `startKoin` y carga el reemplazo al final.

### Android

En Android llama a `startKore()` en `Application.onCreate`. Para pasar el contexto de Android, agrega
`io.insert-koin:koin-android` y usa `androidContext`.

```kotlin
import android.app.Application
import com.ejemplo.app.startKore
import org.koin.android.ext.koin.androidContext

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        startKore { androidContext(this@App) }
    }
}
```

Con un launcher Android separado y `kore { androidHost("com.ejemplo.app") }`, importa el
`startKore` generado en el `namespace` del launcher. Ese arranque delega a la app compartida
e inicia el puente en las variantes depurables habilitadas. Consulta la
[guía MCP](../site/src/content/docs/guias/mcp.md).

### Proyectos multimódulo

1. Aplica `id("com.gucodero.kore")` en cada feature, en los módulos compartidos que tengan registros y en la app.
   Declara sus dependencias Gradle como de costumbre. El plugin usa la ruta Gradle como id del módulo.
2. Marca la app con `kore { app() }`. Kore también lo infiere con `application` o `com.android.application`.
3. Para las fuentes remotas HTTP, configura un cliente en el módulo de red. [Clientes HTTP](#6-clientes-http).
4. Importa `startKore` desde el paquete generado y llama a `startKore()`.
   El paquete sale de `kore { packageName.set("com.ejemplo.app") }`, el `namespace` de Android o el `group`
   de Gradle, en ese orden.

Cada módulo de Koin incluye los registros que el procesador descubre en su classpath de compilación. Si dos
features dependen de la red con `implementation`, las dos incluyen el módulo de red y la app lo carga con ellas.
Koin carga una sola vez el mismo módulo aunque llegue por los dos caminos.

La [demo de escritorio](../samples/desktop/README.md) usa un motor HTTP simulado en memoria que registra con `serverModule`.

Para omitir una feature, usa `kore { exclude(":feature:x") }` con su ruta Gradle. El procesador comprueba que
el id aparezca en una pista visible o en sus inclusiones. Si otra pista que vas a cargar ya incluye ese
módulo, excluye también esa pista o recompila el módulo que la publica sin esa inclusión. La exclusión se aplica
al registro de Koin y a la validación de clientes HTTP de la app. Las dependencias de Gradle siguen en el classpath.

## 5. Las capas

El ViewModel pide un caso de uso cuando una operación tiene reglas o coordina varios pasos. Para una lectura o una
escritura directa, puede pedir la interfaz del repositorio. En este ejemplo simplificado, `NotesViewModel` agrega con `AddNoteUC` y
lee y borra con `NotesRepository`. Kore comprueba las declaraciones y sus nombres. La dirección de las dependencias
entre capas queda para una etapa de la [hoja de ruta](hoja-de-ruta.md).

### El dominio

`@UseCase` marca una operación del dominio y Kore la registra como `factory { }`, con una instancia nueva por
petición. Aquí limpia el texto y delega el alta en el repositorio.

```kotlin
import com.gucodero.kore.output.Output
import com.gucodero.kore.output.map

@UseCase
class AddNoteUC(private val repository: NotesRepository) {
    suspend operator fun invoke(text: String): Output<AddNoteResult, NotesError> =
        repository.add(text.trim()).map { AddNoteResult(it) }
}

data class AddNoteResult(val note: Note)
```

- **El nombre es `<Base>UC`**, con una base como `AddNote`. Declara un solo `operator fun invoke` público, que puede
  suspender. Las demás funciones y propiedades declaradas son privadas, salvo las que sobrescriben miembros.
  Se permiten tipos anidados.
- **Los tipos propios de `invoke` siguen la base.** A lo sumo un parámetro puede ser de una clase del mismo paquete,
  y se llama `<Base>Params`. Para el retorno, incluso dentro de tipos como `Result` o `Flow`, las clases del mismo
  paquete se llaman `<Base>Result`. Se dejan fuera los tipos anidados en el caso de uso y los de otros paquetes.
  Para los parámetros se mira el tipo del parámetro, sin recorrer sus argumentos de tipo.

### Los datos

`@Repository` marca la implementación en datos. `<Base>RepositoryImpl` implementa directamente una única interfaz
llamada `<Base>Repository`. Puede implementar otras interfaces y la del repositorio puede estar en otro módulo
Gradle. Kore registra el envoltorio de las funciones en cola por la interfaz del dominio.
Consulta las [reglas de las colas](procesador.md#las-colas-de-los-repositorios).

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
        remote.add(NewNoteDto(text)).mapFailure { NotesError.Unavailable }
}
```

`@RemoteDS` y `@LocalDS` marcan fuentes remotas y locales. Cada fuente lleva una sola
anotación de este tipo y su nombre termina como el de la anotación. Con `networking()`,
puedes declarar el contrato HTTP directamente en una interfaz:

```kotlin
@RemoteDS(client = "notes")
interface NotesRemoteDS {
    @Post("notes")
    suspend fun add(@Body note: NewNoteDto): NetworkOutput<Note>
}

@Serializable
data class NewNoteDto(val text: String)

@Serializable
data class NoteDto(val id: Int, val text: String)

@DtoMapper
fun NoteDto.toNote(): Note = Note(id, text)
```

El repositorio usa `mapFailure` de `com.gucodero.kore.output` para traducir el
`NetworkError` a `NotesError` y conservar el dato cuando la operación tiene éxito.
Kore genera la implementación y registra una fábrica de la interfaz. Con
`@RemoteDS(client = "notes")`, la app carga un módulo que declara
`@HttpClientInstance("notes")`. Si omites `client`, la interfaz pide el cliente
declarado con `@HttpClientInstance` sin nombre. Consulta las [reglas de las fuentes
remotas HTTP](procesador.md#fuentes-remotas-http).

Para una conexión WebSocket o un SDK, implementa una clase `@RemoteDS` con sus dependencias
en el constructor. Kore registra una fábrica de la clase en Koin.

Para un tipo de fuente propio, declara una anotación con `@DataSource` y un nombre que termine en `DS`. Por ejemplo,
`@DataSource annotation class MemoryDS` marca `AppMemoryDS` con `@MemoryDS`, como en
[`fixtures/`](../fixtures/README.md). La anotación puede vivir en otro módulo Gradle.

Las clases de casos de uso, repositorios y fuentes son concretas, públicas o `internal`, sin parámetros de tipo ni
`inner`. Su constructor primario también es público o `internal`.

Las funciones `suspend` del contrato del repositorio pasan por el envoltorio de cola por defecto.
Las funciones sin `suspend` y las que devuelven `Flow` o un subtipo pasan directo. La clave por
defecto incluye el nombre calificado de la interfaz, el nombre de la función, los tipos de sus
parámetros y los límites de sus parámetros genéricos. `@QueueKey` y `@SharedQueue` solo se admiten
en funciones en cola. `@Concurrent` hace que una función encolable pase directo. En la clase, se
aplica a todas las funciones. Si una función que ya pasa directo por su firma o por la anotación
de clase declara `@Concurrent`, el procesador emite un error. Consulta
[Coordinación](../site/src/content/docs/guias/coordinacion.mdx) y
[Resultado](../site/src/content/docs/guias/resultado.mdx).

### Lo que se inyecta sin capa

- **`@Single`** comparte una instancia, creada la primera vez que se pide. Sirve para una caché o una sesión.
- **`@Factory`** crea una instancia cada vez que se pide. Sirve para objetos sin capa que deben crearse por separado.
- **`@Named("x")`** va en un parámetro y pide el registro con el qualifier `"x"`. Para declarar ese registro, usa
  `@Single(name = "x")` o `@Factory(name = "x")`. El nombre distingue registros del mismo tipo. Con un valor vacío
  en `name`, el registro queda sin qualifier. En el parámetro, un valor en blanco se lee como ausencia de qualifier.

`@Single` y `@Factory` van en una clase con las mismas reglas de constructor o en una función de primer nivel,
pública o `internal`, sin sobrecargas en su paquete, sin extensión, sin genéricos y sin `suspend`. Una función se
registra por su tipo de retorno resuelto, que puede ser inferido y debe ser no nulo y distinto de `Unit` y `Nothing`.
En una clase, `binds` permite pedir la definición también por sus supertipos. Cada declaración lleva una sola
anotación de registro. Todas estas anotaciones vienen en `com.gucodero.kore`.

## 6. Clientes HTTP

Activa `kore { networking() }` en el módulo de red y en cada módulo que declara una interfaz
`@RemoteDS`. Agrega un motor de Ktor por plataforma. El ejemplo JVM usa
`io.ktor:ktor-client-cio`, junto con `ktor-client-content-negotiation` y
`ktor-serialization-kotlinx-json`, todos con la misma versión de Ktor.

```kotlin
import com.gucodero.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

@HttpClientInstance("notes")
internal fun notesClient(): HttpClient = HttpClient(CIO) {
    expectSuccess = true
    defaultRequest { url("https://notas.example/") }
    install(ContentNegotiation) { json() }
}
```

La barra final de la URL base permite resolver las rutas relativas de las interfaces.
El cliente y la interfaz pueden estar en módulos distintos. La app comprueba al compilar
que encuentre cada cliente pedido y que cada nombre se registre una sola vez. Koin cierra
los clientes registrados con `@HttpClientInstance` al cerrar la aplicación.

En las pruebas, registra un `fakeHttpClient` con el mismo calificador que pide la interfaz.
El cliente de prueba simula el servidor y configura JSON. Puedes comprobar la petición y el
`NetworkOutput` que devuelve la fuente sin abrir conexiones.

## 7. Los tests

En este ejemplo de prueba, crea el ViewModel dentro de `runKoreTest { }`, conecta el despacho que genera Kore y envía un intent.
`awaitIdle(viewModel)` espera a que el despacho termine. Agrega `@file:OptIn(KoreInternalApi::class)`
al archivo de prueba para usar `bindKoreIntents`.

```kotlin
@Test
fun givenDraft_whenEdited_thenUpdatesState() = runKoreTest {
    val repository = FakeNotesRepository()
    val viewModel = NotesViewModel(SavedStateHandle(), AddNoteUC(repository), repository).also { viewModel ->
        viewModel.bindKoreIntents { intent -> dispatchNotesViewModelIntent(viewModel, intent) }
    }

    viewModel.execUiIntent(NotesUiIntent.UpdateDraft("Llamar a Ana"))
    awaitIdle(viewModel)

    assertEquals("Llamar a Ana", viewModel.uiState.draft)
}
```

Todo lo demás (la configuración, los efectos, los substates, los errores) está en [Testear un ViewModel](testear.md).
La demo prueba la app entera con Compose, Koin y el motor simulado en
[`AppTest`](../samples/desktop/app/src/test/kotlin/com/gucodero/kore/sample/app/AppTest.kt).
