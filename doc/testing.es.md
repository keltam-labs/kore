# Pruebas unitarias, de UI y de integración

[English](testing.md)

| Nivel | Qué comprueba | Dónde vive | Clase | Herramientas | Qué se sustituye | Tarea Gradle |
|---|---|---|---|---|---|---|
| Unitaria | Estado, efectos o resultado de un tipo | `commonTest` del módulo | `NotesViewModelTest` | `runKoreTest`, Mokkery, `kotlin.test` | Interfaces externas al tipo, con casos de uso reales | `desktopTest` o `testAndroidHostTest` |
| UI | Interacciones y contenido de la pantalla real | `ui/src/desktopTest` | `NotesScreenTest` | `runComposeUiTest`, Koin y Mokkery | Repositorios o fuentes externas a la pantalla | `desktopTest` |
| UI de Android | Arranque, recursos y configuración de la raíz | `apps/main/src/androidHostTest` | `AndroidAppTest` | Robolectric y JUnit 4 | Entorno Android en la JVM | `testAndroidHostTest` |
| Integración | Capa de datos real desde el repositorio o la fuente remota | `data/src/commonTest` | `NotesRepositoryIntegrationTest` o `NotesRemoteDSIntegrationTest` | `runTest`, `fakeHttpClient` y MockEngine | Servidor externo. Base de datos en memoria si existe | `desktopTest` o `testAndroidHostTest` |

En un proyecto de la CLI, `./gradlew desktopTest testAndroidHostTest` ejecuta los tres niveles.
Los tests de `commonTest` también corren en los demás targets del módulo. En la muestra JVM
`samples/desktop`, las pruebas viven en `src/test` y corren con
`./gradlew :samples:desktop:feature:notes:test :samples:desktop:app:test`.

## Pruebas unitarias

`kore-test` trae lo necesario para probar un `KoreViewModel` en un test común (`commonTest`), en cualquier
plataforma: `runKoreTest { }`, que corre el test con los dispatchers de Kore cambiados por uno de test;
`awaitIdle` y `awaitCondition`, que esperan a que el ViewModel termine o a que se cumpla una condición y fallan con
un mensaje claro si no pasa, y `collectUiEffects`, que junta los efectos que envía el ViewModel.
Los tests de Kore usan este mismo artefacto.

## Qué se prueba y qué se sustituye

El tipo bajo prueba es real. Mokkery sustituye interfaces externas, como repositorios, fuentes de datos y servicios.
Para probar un ViewModel, construye sus casos de uso reales e inyecta los mocks en sus constructores.
Para probar un caso de uso, llama a su único `invoke` y comprueba el resultado y las llamadas al repositorio.
Para probar un repositorio, sustituye sus fuentes. Los mappers son funciones puras y se prueban sin mocks.

El módulo `fixture` reúne los builders de modelos que comparten los tests de `data` y `ui`.
Los builders de `Params` y `Result` de cada caso de uso viven junto a su test en `commonTest` de `domain`.
Cada función da valores por defecto que el test puede
sobrescribir, por ejemplo `buildNote(text = "Water plants")`. El mock se crea en el test que define su comportamiento.

## La dependencia

Con Kotlin 2.5.x, el plugin de Kore configura Mokkery 3.7.0 para tests de KMP, JVM y Android.
Para los tests unitarios de apps con Kotlin integrado de AGP 9, declara
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` en el bloque `plugins` de la raíz.
Con una versión de Kotlin incompatible, Kore omite Mokkery y avisa una vez por build.
`kore { mocks = false }` lo desactiva sin aviso. Usa `kore { testing() }` para agregar `kore-test` de forma independiente.

Si configuras las dependencias a mano, aplica `id("dev.mokkery") version "3.7.0"` al módulo y agrega lo siguiente.

```kotlin
// build.gradle.kts del módulo con los ViewModels
kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("com.keltam.kore:kore-test:<version>")
        }
        // El test usa bindKoreIntents, que requiere este opt-in.
        matching { it.name.endsWith("Test") }.configureEach {
            languageSettings.optIn("com.keltam.kore.KoreInternalApi")
        }
    }
}
```

`kore-test` trae `kotlinx-coroutines-test` como `api`: `runTest`, `TestScope`, `advanceTimeBy` y los
dispatchers de test quedan a mano sin otra dependencia. Usa la misma versión que `kore`.

## Un test

```kotlin
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verifySuspend

class SessionViewModelTest {

    @Test
    fun givenOpenSession_whenClose_thenStateIsClosedAndSendsClosed() = runKoreTest {
        val repository = mock<SessionRepository>()
        everySuspend { repository.close() } returns Unit
        val viewModel = SessionViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = repository,
        )
        viewModel.bindKoreIntents { intent ->
            dispatchSessionViewModelIntent(
                viewModel = viewModel,
                intent = intent,
            )
        }
        val effects = collectUiEffects(handler = viewModel)

        viewModel.execUiIntent(intent = SessionUiIntent.Close)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = SessionUiState(open = false),
            actual = viewModel.uiState,
        )
        assertEquals(
            expected = listOf<SessionUiEffect>(element = SessionUiEffect.Closed),
            actual = effects,
        )
        verifySuspend { repository.close() }
    }
}
```

Paso a paso:

1. **`runKoreTest { }`** en lugar de `runTest { }`. Mientras dura el bloque, `KoreDispatchers.provider` es uno con
   un `UnconfinedTestDispatcher` del reloj del test; al terminar, aunque el test falle, vuelve el que había.
2. **El ViewModel se construye dentro del bloque.** Lee `KoreDispatchers.provider` al construirse y lo usa toda su
   vida: uno construido fuera (en una propiedad de la clase de test, por ejemplo) corre en los dispatchers de la
   plataforma.
3. **`bindKoreIntents`** conecta el despacho de intents con la función que genera Kore para cada `@KoreModel`,
   `dispatch<ViewModel>Intent`: es `internal`, así que la ve el test del mismo módulo Gradle. En la app lo conecta
   el módulo de Koin generado. Se conecta una sola vez por ViewModel. Sin
   `bindKoreIntents`, los intents esperan sin atenderse: a los 5 segundos del primer intent Kore avisa una vez en
   `UncaughtIntentErrors`, y el mensaje de `awaitIdle` sugiere esa causa.
4. **`collectUiEffects(handler = viewModel)`** empieza a recibir los efectos hasta que termine el test y devuelve la lista que
   los va juntando, en orden. Cada efecto queda en la lista en cuanto se envía, sin avanzar el reloj, y los que se
   enviaron antes de llamarla llegan enseguida. Como cada efecto se entrega una sola vez, el test no colecta además
   con `viewModel.collectUiEffects { }`. Recibe con un `UnconfinedTestDispatcher`, que es API experimental de
   coroutines, pero el opt-in queda dentro de `kore-test`: el test no necesita `@OptIn`.
5. **`execUiIntent`** envía el intent, como la pantalla. Con el dispatcher de `runKoreTest`, el intent empieza a
   correr ahí mismo, sin avanzar el reloj, hasta su primera suspensión.
6. **`awaitIdle(owner = viewModel)`** espera a que no queden intents en curso: cada intent cuenta desde que se envía hasta
   que termina su corrutina, con lo que lanzó dentro (`coroutineScope { launch { } }`, `awaitAll`), y también los
   intents que envió a su vez. Después, el test afirma sobre `uiState`, los substates o los efectos recibidos.
7. **`verifySuspend`** comprueba la llamada una vez que termina el intent. Para trabajo independiente,
   espera con `awaitCondition` un cambio observable de estado y verifica la llamada una sola vez.

## Esperar

| Función | Espera a | Al agotarse el tiempo (10 s por defecto) |
|---|---|---|
| `awaitIdle(owner = viewModel)` | Que el ViewModel no tenga intents en curso | Falla con `AssertionError`: «`SessionViewModel` still has pending intents after waiting 10s (did you forget to call bindKoreIntents?)» |
| `awaitCondition { condition }` | Que la condición se cumpla; la vuelve a evaluar cada pocos milisegundos | Falla con `AssertionError`: «awaitCondition was not satisfied after waiting 10s» |

`awaitIdle` es la que conviene casi siempre. `awaitCondition` sirve para lo que no cuenta como intent en curso: lo que
el ViewModel lanza aparte en su `viewModelScope` (una suscripción a un `Flow`, `onSignal`) o un error que llega a
`UncaughtIntentErrors`. Las dos aceptan otro plazo: `awaitIdle(owner = viewModel, timeout = 2.seconds)`.

Las dos vuelven sin suspender si el ViewModel ya está ocioso o la condición ya se cumple. Si no, esperan con el reloj
real, en un hilo de `Dispatchers.Default`: el intent puede estar esperando a otro hilo (un
`withContext(context = Dispatchers.Default)` en un repositorio) y con el reloj del test el plazo vencería enseguida. Mientras
esperan, el test queda suspendido y `runTest` avanza el reloj del test, así que los temporizadores del ViewModel
pueden vencer entretanto (ver abajo).

## Temporizadores

El `viewModelScope` corre en el dispatcher del test, así que los substates temporizados (`enable(duration = …)`),
`singleJobHandler()` y cualquier `delay` del ViewModel usan el reloj virtual: no tardan en tiempo real, y el test los
controla con `advanceTimeBy` y `runCurrent`.

```kotlin
@Test
fun givenSaved_whenTwoSecondsPass_thenToastCloses() = runKoreTest {
    val viewModel = newViewModel()

    viewModel.execUiIntent(intent = EditorUiIntent.Save)
    assertTrue(actual = viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())

    advanceTimeBy(delayTimeMillis = 2_001)
    assertFalse(actual = viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())
}
```

Para comprobar un substate temporizado antes de que venza, el test lo mira antes de llamar a `awaitIdle` o
`awaitCondition`, o sin esperar si el intent no suspende: mientras el test espera, `runTest` salta el tiempo del
temporizador.

`enable()` habilita el substate en el slot de la clase del valor, aunque se declare con su supertipo, así que el test
lo observa por esa clase concreta (`EditorUiSubstate.Saved`). Para el slot de un supertipo, el ViewModel usa
`enableUiSubstate(kClass = Supertype::class, value = value)` y el test lo observa por el supertipo.

## Errores no atrapados

Un error que se escapa de una `@Action` no hace fallar el test: el runtime lo atrapa, sigue con el siguiente intent
y lo entrega a `UncaughtIntentErrors`, que por defecto imprime la traza. Para comprobarlo, el test instala un
registro y lo quita al terminar, porque es un objeto único:

```kotlin
private val errors = mutableListOf<Throwable>()

@BeforeTest fun setUp() = UncaughtIntentErrors.install { errors += it }

@AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()
```

## Lo que hay que saber

- **No instala `Dispatchers.Main`.** Con el proveedor de `runKoreTest`, Kore no lo usa: el `viewModelScope` y los
  intents corren en el `DispatcherProvider`. Solo lo necesita el código propio que lance en `Dispatchers.Main`
  directamente (o un `ViewModel` de androidx sin scope propio, cuyo `viewModelScope` usa `Dispatchers.Main`); ese
  test llama a `Dispatchers.setMain(StandardTestDispatcher())` antes de `runKoreTest` y a `Dispatchers.resetMain()`
  al terminar. `setMain` y `resetMain` son API experimental de coroutines: ese test lleva
  `@OptIn(ExperimentalCoroutinesApi::class)`, y también el que use `UnconfinedTestDispatcher` por su cuenta.
- **No fija un hilo.** Tras suspender, la corrutina sigue en el hilo que la reanuda. Para comprobar qué corre en
  `main`, el test instala a mano en `KoreDispatchers.provider` un `DispatcherProvider` con un
  `StandardTestDispatcher` propio del mismo `testScheduler`, distinto del de `runTest`, y lo restaura al terminar.
- **Al terminar el bloque, `runTest` corre lo que quede en el reloj del test.** Una corrutina del `viewModelScope`
  que repite un `delay` para siempre (un sondeo) no lo deja terminar: el test cancela antes el `viewModelScope`
  (`viewModel.viewModelScope.cancel()`, con la extensión de androidx).
- **`KoreDispatchers.provider` es uno solo para todo el proceso.** Los tests que lo cambian no corren en paralelo
  dentro del mismo proceso.

## Probar la pantalla

`kore new screen` genera la prueba del ViewModel y otra de la pantalla. Declara las constantes
en el objeto `<X>Tags` junto a `<X>Screen`. El tag identifica un control de Compose y queda fuera
del contrato MVI. Usa `<screen>.<element>` en minúsculas, por ejemplo `notes.add`, y agrega el
ID estable para filas repetidas, como `notes.delete.1`. Aplica `Modifier.testTag(tag = NotesTags.ADD)`
al botón. El texto sirve para comprobar lo que ve la persona y el tag permanece al traducirlo.

Cada componente declara los tags de los controles que crea. El chat de Kore encapsula sus botones
y su campo de entrada sin exponer tags. Por eso `AppChatTest` usa el texto de los botones y la
descripción accesible del campo. Si cambia el idioma, revisa esos selectores.

Importa `androidx.compose.ui.test.v2.runComposeUiTest` para que Compose encole las corrutinas del test.
En un host, `Stateful<VM>` usa el ViewModel de la entrada si coinciden el propietario y la clase.
Fuera del host, lo resuelve con `koinViewModel`. En la feature construye el ViewModel real con
`SavedStateHandle`, sus casos de uso reales y el repositorio de Mokkery. En `commonTest`, una sola función por ViewModel
construye la instancia y conecta `bindKoreIntents` al despacho de KSP. La prueba unitaria y la de
pantalla llaman a esa función, como `notesViewModel(repository = repository)` en la muestra.
Solo la prueba de pantalla registra esa instancia en Koin y lo cierra en `@AfterTest`.
`ScreenPreview` omite esta resolución y sirve para previews.

```kotlin
@OptIn(ExperimentalTestApi::class)
class NotesScreenTest {
    @AfterTest
    fun stopKoinAfterTest() {
        stopKoin()
    }

    @Test
    fun givenEmptyList_whenAddingNote_thenShowsNote() = runComposeUiTest {
        val repository = mock<NotesRepository>()
        val note = buildNote(text = "Water plants")
        everySuspend { repository.notes() } returns Output.Success(data = emptyList())
        everySuspend { repository.add(text = note.text) } returns Output.Success(data = note)
        val vm = notesViewModel(repository = repository)
        startKoin { modules(modules = module { viewModel { vm } }) }
        setContent {
            NotesScreen()
        }
        waitUntil(timeoutMillis = 5_000) { vm.uiState.notes is ResourceState.Success }
        onNodeWithText(text = "No notes").assertIsDisplayed()

        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = note.text)
        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft == note.text }
        onNodeWithTag(testTag = NotesTags.ADD).performClick()

        waitUntil(timeoutMillis = 5_000) { vm.uiState.draft.isEmpty() }
        onNodeWithText(text = note.text).assertIsDisplayed()
        verifySuspend { repository.add(text = note.text) }
    }
}
```

`waitForIdle()` espera a Compose. Para una corrutina del ViewModel usa `waitUntil` con una
condición observable y un límite. No anides `runKoreTest` en `runComposeUiTest`. Los tests que
usan Koin global se ejecutan en serie y `@AfterTest` cierra Koin incluso si falla una aserción.

Para comprobar navegación monta la raíz con `startKore()` y `setContent { App() }`, pulsa el control
y comprueba el destino visible. El plugin genera `KoreStart.kt` en la app y KSP genera `koreModules`.
El arranque carga esos módulos después de la configuración inicial. La feature usa su propio módulo
de test porque carece del arranque de la app.

`kore init` declara Compose UI Test y el runtime de escritorio en el proyecto generado. En
`androidHostTest` de la app compartida agrega Robolectric, Activity Compose y JUnit, y activa
`isIncludeAndroidResources` en `withHostTest`. El test monta `App()` en una `ComponentActivity`
y comprueba que Compose recibe el idioma configurado. Las interacciones se cubren en escritorio.
El catálogo limita esas dependencias a los targets que las usan. `testing()` agrega `kore-test`
sin arrastrar Compose ni Robolectric a `commonTest`.

## Integración de datos

Prueba la capa de datos real en `data/src/commonTest`. Si hay repositorio, empieza por su contrato.
`kore new repository` genera `<X>RepositoryIntegrationTest` con el almacén real en memoria.
Si usas una base de datos, crea una en memoria por prueba.

Cuando no hay repositorio, empieza por la fuente remota. `kore new api` genera
`<X>RemoteDSIntegrationTest` y la receta `// kore:test api v3` en el contrato.
Como en CI, crea la API con `kore new api profile Profile` en la feature `profile`.
Para regenerar su prueba, ejecuta `kore new test profile ProfileRemoteDS --force`.

Sustituye el servidor con `fakeHttpClient`. En el caso de éxito comprueba que `request.method` es
`HttpMethod.Get` y que `request.url.encodedPath` es `/items`. Devuelve JSON con
`Content-Type: application/json` y compara `Output.Success` con la lista de modelos esperada.
Así se ejercitan la decodificación del DTO y el mapper real desde la implementación generada de
`@RemoteDS`. Ante un rechazo HTTP, comprueba el tipo de error y el código de respuesta.

```kotlin
@Test
fun `Given an HTTP error when fetching items then the status code is preserved`() = runTest {
    val client = fakeHttpClient {
        respond(
            content = "",
            status = HttpStatusCode.BadRequest,
        )
    }
    try {
        val remote = ProfileRemoteDSImpl(
            client = client,
            errorMapper = null,
        )

        val result = remote.items()

        val error = assertIs<NetworkError.Http>(
            value = assertIs<Output.Failure<NetworkError>>(value = result).error,
        )
        assertEquals(
            expected = 400,
            actual = error.code,
        )
    } finally {
        client.close()
    }
}
```

### Fuentes remotas HTTP

Usa `fakeHttpClient` para responder sin red. Si la fuente pide
`@RemoteDS(client = "status")`, registra el cliente de prueba en Koin con
`single(named("status")) { client }` o pásalo al proveedor con ese nombre.
El fixture usa este segundo camino con `@HttpClientInstance(name = "status")`.
[Prueba del cliente con nombre](../fixtures/app/src/commonTest/kotlin/com/keltam/kore/fixtures/app/WiringTest.kt#L164).
