# Testear un ViewModel

`kore-test` trae lo necesario para probar un `KoreViewModel` en un test común (`commonTest`), en cualquier
plataforma: `runKoreTest { }`, que corre el test con los dispatchers de Kore cambiados por uno de test;
`awaitIdle` y `awaitCondition`, que esperan a que el ViewModel termine o a que se cumpla una condición y fallan con
un mensaje claro si no pasa, y `collectUiEffects`, que junta los efectos que envía el ViewModel.
Los tests de Kore usan este mismo artefacto.

## Probar la pantalla

Para cada `@KoreScreen`, KSP busca en el mismo paquete la clase `<X>ViewModel` con `@KoreModel`.
La función se llama `<X>Screen` también en diálogos y hojas, y usa `Stateful<XViewModel> { … }` sin recibir el ViewModel.
En un test de Compose sin host, registra el ViewModel en un módulo de Koin. Para probar solo la UI,
usa el estado de `ScreenPreview` sin iniciar Koin.

```kotlin
setContent {
    ScreenPreview(NotesUiState()) { NotesScreen() }
}
```

## La dependencia

```kotlin
// build.gradle.kts del módulo con los ViewModels
kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("com.keltam.kore:kore-test:<versión>")
        }
        // El test conecta el despacho de intents con bindKoreIntents, que pide este opt-in.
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
class SessionViewModelTest {

    @Test
    fun givenOpenSession_whenClose_thenStateIsClosedAndSendsClosed() = runKoreTest {
        val viewModel = SessionViewModel(SavedStateHandle(), FakeSessionRepository())
        viewModel.bindKoreIntents { intent -> dispatchSessionViewModelIntent(viewModel, intent) }
        val effects = collectUiEffects(viewModel)

        viewModel.execUiIntent(SessionUiIntent.Close)
        awaitIdle(viewModel)

        assertEquals(SessionUiState(open = false), viewModel.uiState)
        assertEquals(listOf<SessionUiEffect>(SessionUiEffect.Closed), effects)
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
4. **`collectUiEffects(viewModel)`** empieza a recibir los efectos hasta que termine el test y devuelve la lista que
   los va juntando, en orden. Cada efecto queda en la lista en cuanto se envía, sin avanzar el reloj, y los que se
   enviaron antes de llamarla llegan enseguida. Como cada efecto se entrega una sola vez, el test no colecta además
   con `viewModel.collectUiEffects { }`. Recibe con un `UnconfinedTestDispatcher`, que es API experimental de
   coroutines, pero el opt-in queda dentro de `kore-test`: el test no necesita `@OptIn`.
5. **`execUiIntent`** envía el intent, como la pantalla. Con el dispatcher de `runKoreTest`, el intent empieza a
   correr ahí mismo, sin avanzar el reloj, hasta su primera suspensión.
6. **`awaitIdle(viewModel)`** espera a que no queden intents en curso: cada intent cuenta desde que se envía hasta
   que termina su corrutina, con lo que lanzó dentro (`coroutineScope { launch { } }`, `awaitAll`), y también los
   intents que envió a su vez. Después, el test afirma sobre `uiState`, los substates o los efectos recibidos.

## Esperar

| Función | Espera a | Al agotarse el tiempo (10 s por defecto) |
|---|---|---|
| `awaitIdle(viewModel)` | Que el ViewModel no tenga intents en curso | Falla con `AssertionError`: «`SessionViewModel` sigue con intents en curso después de esperar 10s» |
| `awaitCondition { condición }` | Que la condición se cumpla; la vuelve a evaluar cada pocos milisegundos | Falla con `AssertionError`: «La condición de awaitCondition no se cumplió después de esperar 10s» |

`awaitIdle` es la que conviene casi siempre. `awaitCondition` sirve para lo que no cuenta como intent en curso: lo que
el ViewModel lanza aparte en su `viewModelScope` (una suscripción a un `Flow`, `onSignal`) o un error que llega a
`UncaughtIntentErrors`. Las dos aceptan otro plazo: `awaitIdle(viewModel, timeout = 2.seconds)`.

Las dos vuelven sin suspender si el ViewModel ya está ocioso o la condición ya se cumple. Si no, esperan con el reloj
real, en un hilo de `Dispatchers.Default`: el intent puede estar esperando a otro hilo (un
`withContext(Dispatchers.Default)` en un repositorio) y con el reloj del test el plazo vencería enseguida. Mientras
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

    viewModel.execUiIntent(EditorUiIntent.Save)
    assertTrue(viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())

    advanceTimeBy(2_001)
    assertFalse(viewModel.isUiSubstateEnabled<EditorUiSubstate.Saved>())
}
```

Para comprobar un substate temporizado antes de que venza, el test lo mira antes de llamar a `awaitIdle` o
`awaitCondition`, o sin esperar si el intent no suspende: mientras el test espera, `runTest` salta el tiempo del
temporizador.

`enable()` habilita el substate en el slot de la clase del valor, aunque se declare con su supertipo, así que el test
lo observa por esa clase concreta (`EditorUiSubstate.Saved`). Para el slot de un supertipo, el ViewModel usa
`enableUiSubstate(Supertipo::class, valor)` y el test lo observa por el supertipo.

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

### Fuentes remotas HTTP

Usa `fakeHttpClient` para responder sin red. Si la fuente pide
`@RemoteDS(client = "status")`, registra el cliente de prueba en Koin con
`single(named("status")) { client }` o pásalo al proveedor con ese nombre.
El fixture usa este segundo camino con `@HttpClientInstance("status")`.
[Prueba del cliente con nombre](../fixtures/app/src/commonTest/kotlin/com/keltam/kore/fixtures/app/WiringTest.kt#L110).
