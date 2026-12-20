# Usar Kore

[English](guide.md)

Esta guía arma una pantalla con Kore de punta a punta: el contrato MVI, el ViewModel, la pantalla de Compose, el
registro en Koin, las capas y las fuentes remotas HTTP. La configuración de Gradle está en
[«Usarlo» del README](../README.es.md#usarlo), los tests en [Pruebas unitarias, de UI y de integración](testing.es.md) y las reglas
que el procesador comprueba al compilar en [El procesador](processor.es.md).

El [tutorial interactivo de Kore](https://docs.keltam.com/kore/es/tutorial/) construye una app de tareas en 13 pasos.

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

Usa `com.keltam.kore.Description` en la clase de cada intent, en la ruta de cada pantalla y en las propiedades que quieras documentar.

Algunas reglas que conviene seguir desde el principio:

- **El estado no guarda lo que se deriva.** Si algo se calcula a partir de otros campos (la lista filtrada), va como
  propiedad calculada del `UiState`, no como campo: así nunca queda desfasado. En la demo, `visibleNotes`.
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

- **El constructor lo llena Koin.** Cada parámetro se pide con `get()`, el `SavedStateHandle` incluido. Uno con
  `@Named(value = "x")` de Kore se pide con ese qualifier, uno que admite null con `getOrNull()`, y uno con valor por
  defecto conserva ese valor (sirve de costura para los tests).
  `defaultUiState` recibe el `SavedStateHandle` como receptor, para armar el estado inicial con los argumentos de
  navegación.
- **Una `@Action` es pública, puede ser `suspend` y recibe el intent o nada, con un `Navigator` opcional al final.**
  No admite parámetros de contexto. Puede atender varios intents (entonces
  su parámetro, si lo tiene, es un supertipo común) o un sealed intermedio, que cubre a todos sus subtipos. Cada
  intent tiene exactamente una: si falta o sobra, la compilación falla.
- **`setUiState { copy(…) }` cambia el estado.** El reductor puede correr más de una vez, así que es puro y no
  suspende: lo que hay que esperar se calcula antes. `uiState` lee el estado actual.
- **`isLoading = true`** enciende la carga global de la pantalla, la que la UI lee con `isLoading()`.
- **`Effect.send()`** envía un efecto, y **`Intent.exec()`** encola otro intent desde el ViewModel (lo usa el ejemplo
  para recargar tras agregar una nota).
- **Los substates** se abren con `value.enable()` (o `enable(duration = 2.seconds)`, que lo cierra solo), se
  reemplazan sin cerrarse con `enableOrReplace()` y se cierran con `disableUiSubstate<T>()`. Un substate que solo
  refleja el estado se declara una vez en el `init` con `deriveUiSubstate(T::class) { state -> … }`: está abierto
  mientras la función devuelve un valor.
- **Los intents empiezan en orden y pueden ejecutarse a la vez.** Kore lanza una corrutina por intent. Un error
  que se escapa de una `@Action` va a `UncaughtIntentErrors` (ver [«Usarlo» en el README](../README.es.md#usarlo)).

Para dos casos especiales, `kore` trae dos ayudas más:

- **`AppSignal`**, para avisar algo entre pantallas que no se conocen: `AppSignal.send(KEY)` (o con un dato) y, en el
  ViewModel que escucha, `onSignal(KEY) { … }`. Es una difusión: llega a quien escucha en ese momento, y nadie más.
  En el ejemplo, la pantalla «About» reinicia las notas y la de notas, que sigue viva detrás, recarga.
- **`singleJobHandler()`**, para un trabajo que se reemplaza en cada llamada, con debounce: una búsqueda mientras se
  escribe. `applyFilter { … }` cancela la llamada anterior y corre la última a los 350 ms (se cambia con
  `debounce`).

## 3. La pantalla

Para cada `@KoreScreen`, KSP busca en el mismo paquete la clase `<X>ViewModel` con `@KoreModel`.
La función se llama `<X>Screen` también en diálogos y hojas, y usa `Stateful<XViewModel> { … }` sin recibir el ViewModel.
El host crea la instancia de la entrada después de los guards. Los demás parámetros necesitan un valor por defecto.
Los composables con `@KoreScreen` o `@KoreShell` no admiten parámetros de contexto.

El `Stateful` de la pantalla usa el ViewModel de su entrada si coinciden el `ViewModelStoreOwner` y el tipo
solicitado, y cualquier otro `Stateful` pide el suyo a Koin.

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
  ViewModel los habilita sobre sí mismo, como cualquier otro (`ErrorNotice(message = message).enable()`), y cada `Stateful` los
  dibuja con el suyo.
- **Las previews** dibujan la pantalla sin ViewModel ni Koin con
  `ScreenPreview(uiState = uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen() }`.
  En la preview, `Stateful` usa el estado y los handlers simulados sin consultar a Koin.

### Navegación

Declara las rutas serializables en `navigation/routes`, conecta cada composable con
`@KoreScreen` y monta el host en la raíz de la app. El botón «About» envía
`NotesUiIntent.OpenAbout`. La acción abre `AboutRoute` con el `Navigator` y declara
esa ruta en `navigatesTo`. El host mantiene la pila y provee el ViewModel de cada destino. Declara `AboutViewModel`
con `@KoreModel`, igual que el ViewModel de Notes.

Para enlazar una pantalla, incluye en el camino cada argumento de ruta sin valor por defecto
como `{field}`. Los campos con valor por defecto pueden ir en la query. Si coinciden varios
patrones, el literal gana en el primer segmento que difiere entre literal y marcador.
`urlFor` publica el enlace cuando este vuelve a la misma ruta con los mismos argumentos.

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

Los grafos comparten Shell, transiciones, hosts y guards. Consulta la
[guía de Navegación](https://docs.keltam.com/kore/es/guides/navigation/) para montar el host
y [Navegación avanzada](https://docs.keltam.com/kore/es/guides/advanced-navigation/) para
configurar el grafo.

### Deep links y herramientas de desarrollo

Cada `@KoreScreen` de tipo `Screen` declara un patrón `deepLink` o `KoreScreen.NO_LINK`.
Los argumentos de ruta sin valor por defecto van en el camino usando su nombre serial,
como `notes/{id}`. Los argumentos con valor por defecto que queden fuera del camino
pueden ir en la query. Desde la app, `KoreNavigation.open(url)` valida la ruta y ejecuta sus guards.
Para entregar una URL de la plataforma, usa `KoreDeepLinks.open(url)`. En Web el host
principal lee la URL de arranque. La [guía de Deep links](../site/src/content/docs/es/guides/deep-links.md)
muestra las entradas de las cuatro plataformas y la configuración en `kore.json`.

`kore docs` genera documentación desde el spec y `kore docs --check` comprueba la salida.
El [driver](../site/src/content/docs/es/guides/driver.md) permite consultar u operar la app en
proceso. El [MCP de desarrollo](../site/src/content/docs/es/guides/mcp.md) expone el spec y
puede conectar una app depurable. El [agente embebido](../site/src/content/docs/es/guides/agent.md)
usa herramientas del driver con una política de permisos.

## 4. El registro en Koin

El plugin de Kore configura el procesador. Aplica `com.keltam.kore` en los módulos que aporten ViewModels,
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
import com.example.notes.startKore
import org.koin.android.ext.koin.androidContext

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        startKore { androidContext(androidContext = this@App) }
    }
}
```

Con un launcher Android separado y `kore { androidHost("com.example.notes") }`, importa el
`startKore` generado en el `namespace` del launcher. Ese arranque delega a la app compartida
e inicia el puente en las variantes depurables habilitadas. Consulta la
[guía MCP](../site/src/content/docs/es/guides/mcp.md).

### Proyectos multimódulo

1. Aplica `id("com.keltam.kore")` en cada feature, en los módulos compartidos que tengan registros y en la app.
   Declara sus dependencias Gradle como de costumbre. El plugin usa la ruta Gradle como id del módulo.
2. Marca la app con `kore { app() }`. Kore también lo infiere con `application` o `com.android.application`.
3. Para las fuentes remotas HTTP, configura un cliente en el módulo de red. [Clientes HTTP](#6-clientes-http).
4. Importa `startKore` desde el paquete generado y llama a `startKore()`.
   El paquete sale de `kore { packageName.set("com.example.notes") }`, el `namespace` de Android o el `group`
   de Gradle, en ese orden.

Cada módulo de Koin incluye los registros que el procesador descubre en su classpath de compilación. Si dos
features dependen de la red con `implementation`, las dos incluyen el módulo de red y la app lo carga con ellas.
Koin carga una sola vez el mismo módulo aunque llegue por los dos caminos.

La [demo de escritorio](../samples/desktop/README.es.md) usa un motor HTTP simulado en memoria que registra con `serverModule`.

Para omitir una feature, usa `kore { exclude(":feature:x") }` con su ruta Gradle. El procesador comprueba que
el id aparezca en una pista visible o en sus inclusiones. Si otra pista que vas a cargar ya incluye ese
módulo, excluye también esa pista o recompila el módulo que la publica sin esa inclusión. La exclusión se aplica
al registro de Koin y a la validación de clientes HTTP de la app. Las dependencias de Gradle siguen en el classpath.

## 5. Las capas

El ViewModel pide un caso de uso cuando una operación tiene reglas o coordina varios pasos. Para una lectura o una
escritura directa, puede pedir la interfaz del repositorio. En este ejemplo simplificado, `NotesViewModel` agrega con `AddNoteUC` y
lee y borra con `NotesRepository`. Kore comprueba las declaraciones, sus nombres y las dependencias entre
los proyectos con capa. El tema y los componentes comunes pertenecen a [`design`](#el-design-system).

### El dominio

`@UseCase` marca una operación del dominio y Kore la registra como `factory { }`, con una instancia nueva por
petición. Aquí limpia el texto y delega el alta en el repositorio.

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

`@RemoteDS` y `@LocalDS` marcan fuentes remotas y locales. Cada fuente lleva una sola
anotación de este tipo y su nombre termina como el de la anotación. Con `networking()`,
puedes declarar el contrato HTTP directamente en una interfaz:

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

El repositorio usa `mapFailure` de `com.keltam.kore.output` para traducir el
`NetworkError` a `NotesError` y conservar el dato cuando la operación tiene éxito.
Kore genera la implementación y registra una fábrica de la interfaz. Con
`@RemoteDS(client = "notes")`, la app carga un módulo que declara
`@HttpClientInstance(name = "notes")`. Si omites `client`, la interfaz pide el cliente
declarado con `@HttpClientInstance` sin nombre. Consulta las [reglas de las fuentes
remotas HTTP](processor.es.md#fuentes-remotas-http).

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
[Coordinación](../site/src/content/docs/es/guides/coordination.mdx) y
[Resultado](../site/src/content/docs/es/guides/result.mdx).

### Lo que se inyecta sin capa

- **`@Single`** comparte una instancia, creada la primera vez que se pide. Sirve para una caché o una sesión.
- **`@Factory`** crea una instancia cada vez que se pide. Sirve para objetos sin capa que deben crearse por separado.
- **`@Named(value = "x")`** va en un parámetro y pide el registro con el qualifier `"x"`. Para declarar ese registro, usa
  `@Single(name = "x")` o `@Factory(name = "x")`. El nombre distingue registros del mismo tipo. Si el nombre está vacío
  o solo contiene espacios, tanto el registro como la inyección se hacen sin qualifier.

`@Single` y `@Factory` van en una clase con las mismas reglas de constructor o en una función de primer nivel,
pública o `internal`, sin sobrecargas en su paquete, sin extensión, genéricos, parámetros de contexto ni `suspend`. Una función se
registra por su tipo de retorno resuelto, que puede ser inferido y debe ser no nulo y distinto de `Unit` y `Nothing`.
En una clase, `binds` permite pedir la definición también por sus supertipos. Cada declaración lleva una sola
anotación de registro. Todas estas anotaciones vienen en `com.keltam.kore`.

### El design system

Pon el tema y los componentes comunes en `:core:design`. Si usas otra ruta, incluye el proyecto en
`settings.gradle.kts`, aplica el plugin de Kore y declara `kore { design() }` o
`kore { layer(KoreLayer.Design) }` en el módulo.
Kore descubre los módulos `design` al evaluar sus proyectos. Con configuración bajo demanda,
si Gradle puede omitir ese proyecto, indica su ruta en el `gradle.properties` de la raíz con
`kore.designModules=:brand:theme`. Separa varias rutas con comas. La lista también declara la
capa `design` para los módulos indicados, salvo que su script declare otra capa explícitamente.

Los módulos `ui`, `app` y `navigation` pueden depender de `design`. Entre los proyectos con
capa conocida, `design` puede depender de `core` y de otros `design`. También admite proyectos
sin capa, como un BOM. `domain`, `data`, `fixture` y `core` quedan fuera de las dependencias hacia `design`.

- **Tema.** En `design` viven los valores concretos de color, tipografía, formas y transparencias.
  Declara un composable `<Prefix>Theme(dark = …) { }` y un objeto con el mismo nombre que exponga
  `.colors`, `.typography`, `.shapes` e `.isDark`. El composable traduce los roles a
  `ColorScheme`, `Typography` y `Shapes` de Material para que sus componentes hereden la marca.
  Marca el composable con `@KoreTheme` de `com.keltam.kore`. Es una función pública de nivel superior,
  sin sobrecargas en su paquete, sin receptor, parámetros de tipo ni parámetros de contexto. El último parámetro es `content: @Composable () -> Unit`
  y los demás tienen valor por defecto. La CLI aplica el tema en la raíz de la app y en las previews
  que genera. Las pantallas leen el objeto.
- **Colores.** Usa un nombre por color según su uso. Para fondos, `background` y `surface`. Para
  texto, `textPrimary` y `textSecondary`. Para bordes, `outline` y `divider`. Usa `brand` en
  rellenos, `accent` en texto, iconos y controles, y `accentContainer` como su fondo suave.
  Para cada estado (`success`, `warning`, `danger`, `info`), define `<status>` para el relleno,
  `<status>Text` para el texto de estado con contraste mínimo de 4.5:1, `<status>Container` para su
  fondo suave y `on<Status>` para contenido sobre el relleno. Usa el rol `on…` correspondiente
  para todo contenido sobre un relleno.
- **Tipografía, formas y transparencias.** Da nombre a los roles de Material y a los del producto.
  Puedes ajustar el peso de un rol. Define un radio con nombre por tipo de pieza. Usa valores con
  nombre para la transparencia, como `Alpha.Disabled` y `Alpha.Hover`.
- **Componentes.** Agrupa los colores de todos los estados en una `data class <Component>Colors`
  con `@Immutable`. Declara `object <Component>Defaults` con `fun colors(…): <Component>Colors`
  que lea del tema. El parámetro `colors` del componente usa esa función como valor por defecto.
  Pide las variantes con nombres como `style`, `tone` o `selected`.
- **Excepciones.** Un mapa, un código de barras, un dibujo, un color elegido por el usuario o el estilo
  monoespaciado de un ticket pueden tener valores propios. Da nombre a la pieza y anota el alcance
  más pequeño con `@OutsideTheme(reason = "…")` para explicar por qué queda fuera del tema.

En este ejemplo abreviado, `DemoTokens` agrupa los roles de la marca y `demoTokens(dark)` elige la
paleta clara u oscura. El ejemplo muestra cómo se conectan esos roles a Material.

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
    val tokens = demoTokens(dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand, onPrimary = colors.onBrand,
        background = colors.background, onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(LocalDemoTokens provides tokens) {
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
    fun colors(tone: NoticeTone): NoticeColors = with(DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(infoText, infoContainer)
            NoticeTone.Warning -> NoticeColors(warningText, warningContainer)
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone),
) {
    Surface(color = colors.container) {
        Text(message, color = colors.text, style = DemoTheme.typography.bodyMedium)
    }
}

@OutsideTheme(reason = "The barcode reader requires black modules on a white background.")
private val barcodeInk = Color.Black
```

#### Qué comprueba Kore

En builds con `design`, Kore revisa las fuentes que compila KSP. En multiplataforma, la
comprobación se limita a las fuentes de `commonMain`. El código de interfaz en los source sets
específicos de cada target, como `androidMain` y `desktopMain`, queda fuera. En `ui` y `app` el diagnóstico indica el archivo
y la línea de cada uso que deba moverse al tema.

| Si Kore encuentra… | Usa… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` o `shapes`, incluso con alias, paréntesis alrededor del receptor o dentro de `with(MaterialTheme) { … }` | El rol equivalente de `<Prefix>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` con canales numéricos o colores de Compose como `Color.White` | Un rol de `<Prefix>Theme.colors`. Se admiten `Color.Transparent` y `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefix>Theme.isDark`. |
| Argumentos `fontSize`, `lineHeight`, `fontFamily` o `letterSpacing`, en llamadas de Compose identificables como `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` o `copy` de un estilo o rol tipográfico | Un rol de `<Prefix>Theme.typography`. |
| `RoundedCornerShape` o `CutCornerShape` con medidas ajenas al tema | Una forma de `<Prefix>Theme.shapes`. Se admiten `CircleShape` y las formas construidas solo con valores de `<Prefix>Theme.shapes`. |
| `copy(alpha = …)` con un número literal sobre un `Color` o un rol de color del tema | Una transparencia con nombre en `Alpha`. |

Kore omite comentarios, el texto de las cadenas, fuentes generadas, funciones de preview y clases
que implementan `PreviewParameterProvider`, incluso a través de un supertipo. Inspecciona el código
dentro de las interpolaciones `${…}`. Usa los símbolos de KSP para identificar las anotaciones y
expandir los alias de tipo. La anotación de Kore `@OutsideTheme` se admite en clases, funciones y
propiedades. `@file:OutsideTheme(reason = "reason")` cubre un archivo. El motivo debe contener texto.

KSP no expone la resolución de todas las expresiones. Kore usa los imports, los ámbitos y los
receptores visibles para identificar los usos. Si un uso coincide con una regla y su identidad
queda ambigua, Kore emite una advertencia incluso en `Strict`. El análisis no cubre todos los
receptores implícitos ni la inferencia de tipos de Kotlin. Con el chequeo activo en estas capas,
Kore desactiva el modo incremental de KSP para que el detector vea todas las fuentes de la
compilación. Agregar o quitar una declaración puede cambiar cómo se resuelve un nombre en otro
archivo.

En `design`, si el módulo declara un `@Composable` público llamado `<X>`, la
`data class <X>Colors` requiere `@Immutable` y un `object <X>Defaults` con una `fun colors(…)`
que devuelva ese tipo. Solo `<X>` puede recibir esos colores entre los composables públicos.
El tema puede recibir su paleta general, por ejemplo `DemoTheme` puede aceptar `DemoColors`
sin los requisitos de colores de componente. La selección de roles, el contraste y el lugar
donde se aplica el tema forman parte de la revisión visual.

La validación de la firma de `@KoreTheme` es estructural y no depende de `designCheck`.

El ajuste `kore { designCheck = KoreModuleCheck.Strict }` es el predeterminado.
`KoreModuleCheck.Warn` informa advertencias y `KoreModuleCheck.Off` omite esta validación en el
proyecto. Importa `com.keltam.kore.gradle.KoreModuleCheck` en el script de Gradle. En builds sin
design system, las reglas de tema quedan desactivadas. Si un launcher de Android configurado
con `androidHost(…)` carece de KSP, `Strict` falla, `Warn` avisa y permite continuar, y `Off`
omite la comprobación.

## 6. Clientes HTTP

Activa `kore { networking() }` en el módulo de red y en cada módulo que declara una interfaz
`@RemoteDS`. Agrega un motor de Ktor por plataforma. El ejemplo JVM usa
`io.ktor:ktor-client-cio`, junto con `ktor-client-content-negotiation` y
`ktor-serialization-kotlinx-json`, todos con la misma versión de Ktor.

```kotlin
import com.keltam.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.serialization.kotlinx.json.json

@HttpClientInstance(name = "notes")
internal fun notesClient(): HttpClient = HttpClient(CIO) {
    expectSuccess = true
    defaultRequest { url(urlString = "https://notes.example/") }
    install(plugin = ContentNegotiation) { json() }
}
```

La función con `@HttpClientInstance` no admite parámetros de contexto.
La barra final de la URL base permite resolver las rutas relativas de las interfaces.
El cliente y la interfaz pueden estar en módulos distintos. La app comprueba al compilar
que encuentre cada cliente pedido y que cada nombre se registre una sola vez. Koin cierra
los clientes registrados con `@HttpClientInstance` al cerrar la aplicación.

En las pruebas, registra un `fakeHttpClient` con el mismo calificador que pide la interfaz.
El cliente de prueba simula el servidor y configura JSON. Puedes comprobar la petición y el
`NetworkOutput` que devuelve la fuente sin abrir conexiones.

## 7. Los tests

En este ejemplo de prueba, crea el ViewModel dentro de `runKoreTest { }`, conecta el despacho que genera Kore y envía un intent.
`awaitIdle(owner = viewModel)` espera a que el despacho termine. Agrega `@file:OptIn(KoreInternalApi::class)`
al archivo de prueba para usar `bindKoreIntents`.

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

Todo lo demás (la configuración, los efectos, los substates, los errores) está en [Pruebas unitarias, de UI y de integración](testing.es.md).

La demo prueba la app con Compose, Koin y el motor simulado en tres suites:

- [`AppTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppTest.kt)
  comprueba el arranque, el manejo de las notas con el driver y la navegación entre pantallas.
- [`AppChatTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppChatTest.kt)
  prueba la interacción con el chat, la aprobación y el rechazo de cambios y los errores de carga.
- [`AppSpecTest`](../samples/desktop/app/src/test/kotlin/com/keltam/kore/sample/app/AppSpecTest.kt)
  valida los esquemas del Kore spec y comprueba que los intents serializados actualizan la entrada de texto.
