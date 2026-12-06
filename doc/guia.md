# Usar Kore

Esta guía arma una pantalla con Kore de punta a punta: el contrato MVI, el ViewModel, la pantalla de Compose, el
registro en Koin y las APIs de Ktorfit. Cada paso tiene su ejemplo en la app de
[`samples/desktop`](../samples/desktop/README.md), que compila y corre en el CI. La configuración de Gradle está en
[«El procesador» del README](../README.md#el-procesador), los tests en [Testear un ViewModel](testear.md) y las reglas
que el procesador comprueba al compilar en [El procesador](procesador.md).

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
    private val api: NotesApi,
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
  `@Named("x")` (el de Koin Annotations, o cualquier `Named` con un `value`) se pide con ese qualifier, uno que admite
  null con `getOrNull()`, y uno con valor por defecto no se pide (sirve de costura para los tests).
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
  `ScreenPreview(uiState, substates = { … }, intents = { on<Intent> { … } }) { NotesScreen(…) }`: el estado sale de la
  preview y cada intent hace lo que la preview declara para su clase.

## 4. El registro en Koin

Cada módulo Gradle con `@KoreModel` tiene un punto de entrada. Una feature declara una clase con `@KoreModule`, y Kore
genera `NotesKore.koinModule`. La app declara una con `@Kore`, que lista sus features, y Kore genera
`AppKore.koinModules`, con el módulo de la app y el de cada feature:

```kotlin
@KoreModule
class NotesKore                                   // en la feature

@Kore(modules = [NotesKore::class])
internal class AppKore                            // en la app

fun main() {
    startKoin { modules(AppKore().koinModules + appModule()) }
    application { Window(onCloseRequest = ::exitApplication) { App() } }
}
```

Lo que no genera Kore (un repositorio, el `HttpClient`) se declara en un módulo de Koin propio y se suma a la lista.
Al compilar la app, Kore comprueba que cada feature listada haya corrido el procesador: si no, la app no compila, en
vez de fallar al abrir la pantalla.

## 5. Las APIs de Ktorfit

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

La API y su instancia pueden estar en módulos distintos: la feature anota en su manifiesto lo que pide, y la app
comprueba al compilar que cada API tenga su instancia. El módulo que declara una `@Api` corre también el procesador
de Ktorfit (ver [«Ktorfit» en el README](../README.md#ktorfit)).

## 6. Los tests

Un ViewModel se prueba sin Koin ni Compose, con `kore-test`: se crea a mano, se conecta su despacho con
`bindKoreIntents` y se le mandan intents dentro de `runKoreTest { }`. `awaitIdle(viewModel)` espera a que termine lo
que esos intents empezaron, y el tiempo virtual hace que un debounce no demore el test:

```kotlin
@Test
fun givenFilter_whenTyping_thenAppliesItOnlyAfterTheDebounce() = runKoreTest {
    val viewModel = NotesViewModel(SavedStateHandle(), FakeNotesApi()).also { viewModel ->
        viewModel.bindKoreIntents { intent -> dispatchNotesViewModelIntent(viewModel, intent) }
    }
    viewModel.execUiIntent(NotesUiIntent.Initialization)
    awaitIdle(viewModel)

    viewModel.execUiIntent(NotesUiIntent.UpdateFilter("ana"))
    advanceTimeBy(400)

    assertEquals(listOf(Note(2, "Llamar a Ana")), viewModel.uiState.visibleNotes.unwrapOrNull())
}
```

Todo lo demás (la configuración, los efectos, los substates, los errores) está en [Testear un ViewModel](testear.md).
La app de ejemplo también tiene un test de Compose de la app entera, con Koin y el servidor de mentira:
[`AppTest`](../samples/desktop/app/src/test/kotlin/com/gucodero/kore/sample/app/AppTest.kt).
