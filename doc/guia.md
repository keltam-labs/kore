# Usar Kore

Esta guía arma una pantalla con Kore de punta a punta: el contrato MVI, el ViewModel, la pantalla de Compose, el
registro en Koin, las capas y las APIs de Ktorfit. Cada paso tiene su ejemplo en la app de
[`samples/desktop`](../samples/desktop/README.md), que compila y corre en el CI. La configuración de Gradle está en
[«Usarlo» del README](../README.md#usarlo), los tests en [Testear un ViewModel](testear.md) y las reglas
que el procesador comprueba al compilar en [El procesador](procesador.md).

El [tutorial interactivo de Kore](https://gucodero.github.io/kore/tutorial/) construye una app de tareas en 13 pasos.

## 1. El contrato

Cada pantalla declara cuatro tipos. Kore los reconoce por sus marcadores, que no tienen miembros:

| Tipo | Marcador | Qué es | Va en |
|---|---|---|---|
| Estado | `UiState` | Todo lo que la pantalla dibuja | Una `data class` inmutable, con valores por defecto |
| Intent | `UiIntent` | Lo que el usuario hace, o lo que la pantalla pide | Una `sealed interface`, con un `data object` o una `data class` por caso |
| Efecto | `UiEffect` | Un aviso de un solo disparo del ViewModel a la UI: navegar, abrir algo fuera de la app | Una `sealed interface` |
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
}

sealed interface NotesUiEffect : UiEffect {
    data object OpenAbout : NotesUiEffect
}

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
}
```

- **El constructor lo llena Koin.** Cada parámetro se pide con `get()`, el `SavedStateHandle` incluido. Uno con
  `@Named("x")` de Kore se pide con ese qualifier, uno que admite null con `getOrNull()`, y uno con valor por
  defecto conserva ese valor (sirve de costura para los tests).
  `defaultUiState` recibe el `SavedStateHandle` como receptor, para armar el estado inicial con los argumentos de
  navegación.
- **Una `@Action` es pública, puede ser `suspend` y recibe el intent o nada.** Puede atender varios intents (entonces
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
- **Los intents se atienden de a uno**, en orden. Un error que se escapa de una `@Action` no tumba la app: va a
  `UncaughtIntentErrors` (ver [«Usarlo» en el README](../README.md#usarlo)).

Para dos casos especiales, `kore` trae dos ayudas más:

- **`AppSignal`**, para avisar algo entre pantallas que no se conocen: `AppSignal.send(KEY)` (o con un dato) y, en el
  ViewModel que escucha, `onSignal(KEY) { … }`. Es una difusión: llega a quien escucha en ese momento, y nadie más.
  En el ejemplo, la pantalla «Acerca de» reinicia las notas y la de notas, que sigue viva detrás, recarga.
- **`singleJobHandler()`**, para un trabajo que se reemplaza en cada llamada, con debounce: una búsqueda mientras se
  escribe. `applyFilter { … }` cancela la llamada anterior y corre la última a los 350 ms (se cambia con
  `debounce`).

## 3. La pantalla

`kore-compose` une la pantalla con su ViewModel. `Stateful<VM> { }` lo pide a Koin; dentro están los interactores:

```kotlin
@Composable
fun NotesScreen(onOpenAbout: () -> Unit) = Stateful<NotesViewModel> {
    val state by uiState()
    val loading by isLoading()

    OnInit { execUiIntent(NotesUiIntent.Initialization) }
    OnUiEffect { effect ->
        when (effect) {
            NotesUiEffect.OpenAbout -> onOpenAbout()
        }
    }

    DialogUiSubstate<NotesUiSubstate.ConfirmDelete> { confirm ->
        ConfirmDeleteDialog(
            note = confirm.note,
            onConfirm = { execUiIntent(NotesUiIntent.ConfirmDelete(confirm.note)) },
            onCancel = ::dismiss,
        )
    }

    NotesContent(state, loading, onAdd = { execUiIntent(NotesUiIntent.Add) })
}
```

- **`OnInit { }`** corre una vez por ViewModel: ahí va el intent de inicialización. Tras recrear el proceso vuelve a
  correr, porque la marca vive en memoria igual que el estado.
- **`OnUiEffect { }`** recibe los efectos de a uno y en orden. La navegación la hace quien conoce las pantallas: la
  pantalla recibe callbacks (`onOpenAbout`) y la app decide.
- **Cada substate tiene su componente.** `DialogUiSubstate`, `BottomSheetUiSubstate` y `FlexModalUiSubstate` (diálogo
  en una ventana ancha y bottom sheet en una angosta) abren su contenido mientras el substate está habilitado, y
  `dismiss()` lo cierra. `SnackbarHostUiSubstate` va en el `snackbarHost` del `Scaffold` y encola los snackbars.
  `UiSubstateIsEnabled<T> { }` dibuja algo en línea mientras el substate esté abierto. Kore no trae tema ni
  componentes visuales: el contenido lo pone la app.
- **Los substates globales** se dibujan una sola vez, en la raíz: `GlobalUiSubstate(substates = { … }) { … }`. Cada
  ViewModel los habilita sobre sí mismo, como cualquier otro (`ErrorNotice(mensaje).enable()`), y cada `Stateful` los
  dibuja con el suyo. En el ejemplo, el aviso de nota repetida.
- **Las previews** dibujan la pantalla sin ViewModel ni Koin con
  `ScreenPreview(uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen(…) }`. El estado sale
  de la preview y cada intent hace lo que la preview declara para su clase.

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
    startKore { modules(serverModule(FakeServer())) }
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

En el ejemplo, `serverModule` aporta el motor de `FakeServer`, que el arranque y el test configuran con distinta
latencia. Kore genera el registro del repositorio y del `HttpClient`.

`startKore { … }` aplica la configuración de Koin (logger, `allowOverride`, `androidContext` y propiedades)
antes de cargar `koreModules`. Los módulos adicionales del bloque también se cargan primero. Si un módulo
adicional y Kore registran la misma clave, gana la definición de Kore con la política predeterminada y el
arranque falla con `allowOverride(false)`. Para reemplazar una definición de Kore, llama a
`loadKoinModules(…)` después de `startKore()` o arranca manualmente con `startKoin` y carga el reemplazo al final.

### Android

Kore no arranca automáticamente: en Android también se llama a `startKore()` en `Application.onCreate`,
y `startKoin { modules(koreModules) }` sigue funcionando. Para pasar el contexto de Android, agrega
`io.insert-koin:koin-android`:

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

### Proyectos multimódulo

1. Aplica `id("com.gucodero.kore")` en cada feature, en los módulos compartidos que tengan registros y en la app.
   Declara sus dependencias Gradle como de costumbre. El plugin usa la ruta Gradle como id del módulo.
2. Marca la app con `kore { app() }`. Kore también lo infiere con `application` o `com.android.application`.
   En la demo de Compose Desktop se declara explícitamente.
3. Importa `startKore` desde el paquete generado y llama a `startKore()`.
   El paquete sale de `kore { packageName.set("com.ejemplo.app") }`, el `namespace` de Android o el `group`
   de Gradle, en ese orden.

Cada módulo de Koin incluye los registros que el procesador descubre en su classpath de compilación. En la
[demo de escritorio](../samples/desktop/README.md), la app depende de notas y de «Acerca de», y las dos features
dependen de la red con `implementation`. Las features incluyen el módulo de red y la app lo carga con ellas.
Koin carga una sola vez el mismo módulo aunque llegue por los dos caminos.

Para omitir una feature, usa `kore { exclude(":feature:x") }` con su ruta Gradle. El procesador comprueba que
el id aparezca en una pista visible o en sus inclusiones. Si otra pista que vas a cargar ya incluye ese
módulo, excluye también esa pista o recompila el módulo que la publica sin esa inclusión. La exclusión se aplica
al registro de Koin y a la validación de Ktorfit de la app. Las dependencias de Gradle siguen en el classpath.

#### Migrar desde las entradas anotadas

- Aplica el plugin en todos los módulos que aportan registros y quita la configuración de KSP y las dependencias
  de Kore que ahora agrega el plugin. Conserva las dependencias Gradle entre los módulos.
- Quita las clases con `@KoreModule` y la lista de `@Kore(modules = …)`. Con `@Kore` sin lista, Kore descubre los
  módulos y conserva `AppKore().koinModules`. Para completar la migración a la app sin anotaciones, quita también `@Kore`,
  marca la app con `app()` e importa la función generada.
- Migra las features junto con la app. Mientras la app tenga una lista explícita, las entradas de esa lista
  siguen siendo necesarias. Al pasar al descubrimiento, recompila con Kore 0.3.0 los módulos que quieras cargar
  para que publiquen sus pistas.

## 5. Las capas

El ViewModel pide un caso de uso cuando una operación tiene reglas o coordina varios pasos. Para una lectura o una
escritura directa, puede pedir la interfaz del repositorio. En el ejemplo, `NotesViewModel` agrega con `AddNoteUC` y
lee y borra con `NotesRepository`. Kore comprueba las declaraciones y sus nombres. La dirección de las dependencias
entre capas queda para una etapa de la [hoja de ruta](hoja-de-ruta.md).

### El dominio

`@UseCase` marca una operación del dominio y Kore la registra como `factory { }`, con una instancia nueva por
petición. En el ejemplo, agregar una nota combina una consulta y un alta bajo el mismo cerrojo:

```kotlin
@Single
class NoteAddLock {
    internal val mutex = Mutex()
}

@UseCase
class AddNoteUC(private val repository: NotesRepository, private val lock: NoteAddLock) {
    suspend operator fun invoke(params: AddNoteParams): AddNoteResult = lock.mutex.withLock {
        val text = params.text.trim()
        if (repository.notes().any { it.text.trim().equals(text, ignoreCase = true) }) {
            AddNoteResult.Duplicate(text)
        } else {
            AddNoteResult.Added(repository.add(text))
        }
    }
}

data class AddNoteParams(val text: String)

sealed interface AddNoteResult {
    data class Added(val note: Note) : AddNoteResult
    data class Duplicate(val text: String) : AddNoteResult
}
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
Gradle. El registro es por la interfaz del dominio: `factory<NotesRepository> { NotesRepositoryImpl(remote = get()) }`.

```kotlin
@Repository
class NotesRepositoryImpl(private val remote: NotesRemoteDS) : NotesRepository {
    override suspend fun notes(): List<Note> = remote.notes()
    override suspend fun add(text: String): Note = remote.add(text)
    override suspend fun delete(id: Int) = remote.delete(id)
}
```

`@RemoteDS` y `@LocalDS` marcan fuentes remotas y locales. Cada fuente lleva una sola anotación de este tipo y se
registra como `factory { }` por su clase. El nombre de la clase termina como el de su anotación. Por ejemplo,
`NotesRemoteDS` usa `NotesApi` y convierte las respuestas del servidor en notas:

```kotlin
@RemoteDS
class NotesRemoteDS(private val api: NotesApi) {
    suspend fun notes(): List<Note> = api.notes().lineSequence().filter { it.isNotBlank() }.map { it.toNote() }.toList()
    // También implementa add y delete.
    private fun String.toNote(): Note = Note(id = substringBefore('|').toInt(), text = substringAfter('|'))
}
```

Para un tipo de fuente propio, declara una anotación con `@DataSource` y un nombre que termine en `DS`. Por ejemplo,
`@DataSource annotation class MemoryDS` marca `AppMemoryDS` con `@MemoryDS`, como en
[`fixtures/`](../fixtures/README.md). La anotación puede vivir en otro módulo Gradle.

Los casos de uso, repositorios y fuentes son clases concretas, públicas o `internal`, sin parámetros de tipo ni
`inner`. Su constructor primario también es público o `internal`.

### Lo que se inyecta sin capa

- **`@Single`** comparte una instancia, creada la primera vez que se pide. Ahí van una caché, la sesión o los
  cerrojos. El repositorio se mantiene sin estado compartido para que sus instancias se puedan cambiar en pruebas
  y la duración de la caché o la sesión se maneje en un solo lugar. En el ejemplo, todas las instancias de
  `AddNoteUC` piden el mismo `NoteAddLock`, que coordina la consulta y el alta entre ellas.
- **`@Factory`** crea una instancia cada vez que se pide. Sirve para objetos sin capa que deben crearse por separado.
- **`@Named("x")`** va en un parámetro y pide el registro con el qualifier `"x"`. Para declarar ese registro, usa
  `@Single(name = "x")` o `@Factory(name = "x")`. El nombre distingue registros del mismo tipo. Con un valor vacío
  en `name`, el registro queda sin qualifier. En el parámetro, un valor en blanco se lee como ausencia de qualifier.

`@Single` y `@Factory` van en una clase con las mismas reglas de constructor o en una función de primer nivel,
pública o `internal`, sin sobrecargas en su paquete, sin extensión, sin genéricos y sin `suspend`. Una función se
registra por su tipo de retorno resuelto, que puede ser inferido y debe ser no nulo y distinto de `Unit` y `Nothing`.
En una clase, `binds` permite pedir la definición también por sus supertipos. Cada declaración lleva una sola
anotación de registro. Todas estas anotaciones vienen en `com.gucodero.kore`.

El ejemplo registra el cliente HTTP de la app con una función. Koin le pasa el motor que aporta `serverModule`:

```kotlin
@Single
internal fun httpClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) { expectSuccess = true }
```

## 6. Las APIs de Ktorfit

Con `kore-ktorfit`, una interfaz de Ktorfit con `@Api` queda registrada en Koin, creada por la instancia de Ktorfit que
le toca. Las instancias son funciones con `@KtorfitInstance`, de primer nivel, cuyos parámetros se piden a Koin:

```kotlin
@Api
interface NotesApi { @GET("notes") suspend fun notes(): String }      // en la feature

@KtorfitInstance                                                       // en la app: la instancia por defecto
internal fun notesKtorfit(httpClient: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://notas.example/").httpClient(httpClient).build()

@KtorfitInstance(name = STATUS_KTORFIT)                                // otra, con nombre
internal fun statusKtorfit(httpClient: HttpClient): Ktorfit = …

@Api(ktorfit = STATUS_KTORFIT)
internal annotation class StatusServerApi                              // un alias de @Api con su instancia

@StatusServerApi
internal interface StatusApi { @GET("status") suspend fun status(): String }
```

La API y su instancia pueden estar en módulos distintos: la pista de cada módulo registra lo que pide y lo que
declara. La app comprueba al compilar que cada API tenga su instancia entre los módulos que carga. Activa
`kore { ktorfit() }` en los módulos que declaren APIs o instancias (ver
[«Ktorfit» en el README](../README.md#ktorfit)).

## 7. Los tests

Un ViewModel se prueba sin Koin ni Compose, con `kore-test`: se crea a mano, se conecta su despacho con
`bindKoreIntents` y se le mandan intents dentro de `runKoreTest { }`. `awaitIdle(viewModel)` espera a que termine lo
que esos intents empezaron, y el tiempo virtual hace que un debounce no demore el test:

```kotlin
@Test
fun givenFilter_whenTyping_thenAppliesItOnlyAfterTheDebounce() = runKoreTest {
    val repository = FakeNotesRepository()
    val addNote = AddNoteUC(repository, NoteAddLock())
    val viewModel = NotesViewModel(SavedStateHandle(), addNote, repository).also { viewModel ->
        viewModel.bindKoreIntents { intent -> dispatchNotesViewModelIntent(viewModel, intent) }
    }
    viewModel.execUiIntent(NotesUiIntent.Initialization)
    awaitIdle(viewModel)

    viewModel.execUiIntent(NotesUiIntent.UpdateFilter("ana"))
    advanceTimeBy(400)

    assertEquals(listOf(Note(2, "Llamar a Ana")), (viewModel.uiState.visibleNotes as ResourceState.Success).data)
}
```

Todo lo demás (la configuración, los efectos, los substates, los errores) está en [Testear un ViewModel](testear.md).
La app de ejemplo también tiene un test de Compose de la app entera, con Koin y el servidor de mentira:
[`AppTest`](../samples/desktop/app/src/test/kotlin/com/gucodero/kore/sample/app/AppTest.kt).
