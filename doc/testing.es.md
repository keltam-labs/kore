# Pruebas unitarias, de UI y de integración

[English](testing.md)

| Nivel | Qué comprueba | Ubicación | Clase | Herramientas | Qué se sustituye | Tarea Gradle |
|---|---|---|---|---|---|---|
| Unitaria | Estado, efectos o resultado de un tipo | `commonTest` del módulo | `NotesViewModelTest` | `runKoreTest`, Mokkery, `kotlin.test` | Interfaces externas al tipo, con casos de uso reales | `desktopTest` o `testAndroidHostTest` |
| UI | Interacciones y contenido de la pantalla real | `ui/src/desktopTest` | `NotesScreenTest` | `runComposeUiTest`, Koin y Mokkery | Repositorios o fuentes externas a la pantalla | `desktopTest` |
| UI de Android | Arranque, recursos y configuración de la raíz | `apps/main/src/androidHostTest` | `AndroidAppTest` | Robolectric y JUnit 4 | Entorno Android en la JVM | `testAndroidHostTest` |
| Integración | Capa de datos real desde el repositorio o la fuente remota | `data/src/commonTest` | `NotesRepositoryIntegrationTest` o `NotesRemoteDSIntegrationTest` | `runTest`, `fakeHttpClient` y MockEngine | Servidor externo. Base de datos en memoria si existe | `desktopTest` o `testAndroidHostTest` |

Si creaste el proyecto con la CLI, `./gradlew desktopTest testAndroidHostTest` ejecuta las pruebas
unitarias, de interfaz y de integración.
Las pruebas de `commonTest` también se ejecutan en las demás plataformas del módulo. En el ejemplo
para JVM (`samples/desktop`), las pruebas están en `src/test`. Ejecútalas con
`./gradlew :samples:desktop:feature:notes:test :samples:desktop:app:test`.

## Pruebas unitarias

Con `kore-test` puedes probar un `KoreViewModel` en `commonTest` en cualquier plataforma.
`runKoreTest { }` usa un dispatcher de prueba para ejecutar las corrutinas de Kore.
Usa `awaitIdle` para esperar a que terminen los intents y `awaitCondition` para esperar a que
se cumpla una condición. Ambas funciones lanzan `AssertionError` si se agota el tiempo.
Con `collectUiEffects` puedes comprobar qué efectos envió el ViewModel y en qué orden.
Kore usa este mismo artefacto en sus pruebas.

## Qué se prueba y qué se sustituye

Prueba la implementación real y sustituye las dependencias externas con mocks de Mokkery.

- Para probar un ViewModel, crea sus casos de uso reales e inyecta los mocks de los repositorios
  o servicios en sus constructores.
- Para probar un caso de uso, llama a su único `invoke` y comprueba el resultado y las llamadas al repositorio.
- Para probar un repositorio, sustituye sus fuentes de datos.
- Prueba los mapeadores como funciones puras, sin mocks.

`kore new repository` guarda en `fixture` las funciones que crean modelos para las pruebas de `data` y `ui`.
Deja las que construyen `Params` y `Result` junto a la prueba de cada caso de uso, en `commonTest`
del módulo `domain`. Define valores por defecto para que cada prueba solo indique los que necesita
cambiar, como en `buildNote(text = "Water plants")`. Crea cada mock en la prueba que define su comportamiento.

## La dependencia

Con Kotlin 2.5.x, el complemento de Kore configura Mokkery 3.7.0 para pruebas de KMP, JVM y Android.
Si tu app usa el Kotlin integrado de AGP 9 y la versión no es 2.5.x, declara
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` en el bloque `plugins` de la raíz.
Con una versión de Kotlin incompatible, Kore omite Mokkery y emite un aviso por compilación.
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

Usa la misma versión de `kore-test` y `kore`. Como `kore-test` expone `kotlinx-coroutines-test`
con `api`, puedes usar `runTest`, `TestScope`, `advanceTimeBy` y los dispatchers de prueba sin agregar
otra dependencia. Para llamar a `bindKoreIntents`, debes aceptar el uso de `KoreInternalApi`.
La CLI agrega `@file:OptIn(KoreInternalApi::class)` al archivo de prueba.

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

1. **Usa `runKoreTest { }` en lugar de `runTest { }`.** Durante la prueba, `KoreDispatchers.provider`
   usa un `UnconfinedTestDispatcher` con el reloj de la prueba. Al salir del bloque, `runKoreTest`
   restaura el proveedor original aunque la prueba falle.
2. **Crea el ViewModel dentro del bloque.** El ViewModel conserva el proveedor que lee al construirse.
   Si lo creas fuera del bloque, por ejemplo en una propiedad de la clase de prueba, usará por defecto
   los dispatchers de la plataforma.
3. **Llama a `bindKoreIntents` una sola vez por ViewModel.** Así conectas los intents con la función
   `dispatch<ViewModel>Intent` que Kore genera para cada `@KoreModel`. Como la función es `internal`,
   puedes llamarla desde las pruebas del mismo módulo de Gradle. En la app, el módulo de Koin que
   genera Kore se encarga de la conexión. Sin ella, los intents quedan pendientes. A los cinco segundos
   del primer intent, Kore envía un único aviso a `UncaughtIntentErrors`. Si se agota el tiempo de
   `awaitIdle`, el mensaje también te recuerda que revises la conexión.
4. **Guarda la lista que devuelve `collectUiEffects(handler = viewModel)`.** Recibe los efectos pendientes
   de inmediato y agrega los demás en orden hasta que termina la prueba, sin que tengas que adelantar
   el reloj. El búfer admite 64 efectos pendientes. Si se llena, Kore descarta los que lleguen y avisa
   a `UncaughtIntentErrors`. Evita llamar también a `viewModel.collectUiEffects { }` porque los dos
   receptores se repartirían los efectos. `kore-test` usa la API experimental `UnconfinedTestDispatcher`
   e incluye el `@OptIn` necesario para esta llamada.
5. **Envía el intent con `execUiIntent`**, igual que la pantalla. Con el dispatcher de `runKoreTest`,
   el intent se ejecuta de inmediato hasta la primera suspensión, sin adelantar el reloj.
6. **Espera con `awaitIdle(owner = viewModel)`.** Kore cuenta cada intent desde que lo envías hasta
   que termina su corrutina, incluidas las corrutinas hijas de operaciones como
   `coroutineScope { launch { } }` y `awaitAll`. También cuenta los intents que se envían desde
   esa acción al mismo ViewModel. Después puedes comprobar `uiState`, los subestados y los efectos.
7. **Comprueba la llamada con `verifySuspend`** cuando termine el intent. Si el trabajo se ejecuta
   por separado, espera a que cambie el estado con `awaitCondition` y verifica la llamada una sola vez.

Para probar la navegación, llama a `collectNavigation(viewModel = viewModel)` antes de enviar el
intent. Usa el objeto `NavigationAssertions` que devuelve para comprobar la secuencia de navegación
con `assertNavigated`, `assertBack`, `assertBackTo` o `assertReplacedAll`. Si la primera orden
pendiente coincide con la esperada, la comprobación la elimina de la lista. Al final, llama a
`assertNoNavigation()` para confirmar que no quedan órdenes pendientes.

## Esperar

| Función | Espera a | Al agotarse el tiempo (10 s por defecto) |
|---|---|---|
| `awaitIdle(owner = viewModel)` | Que el ViewModel no tenga intents en curso | Falla con `AssertionError`: «`SessionViewModel` still has pending intents after waiting 10s (did you forget to call bindKoreIntents?)» |
| `awaitCondition { condition }` | Que se cumpla la condición (la revisa cada 5 ms) | Falla con `AssertionError`: «awaitCondition was not satisfied after waiting 10s» |

Usa `awaitIdle` en la mayoría de las pruebas. Para el trabajo que el ViewModel inicia por separado
en `viewModelScope`, como una suscripción a un `Flow` o un listener de `onSignal`, usa `awaitCondition`.
También te sirve para esperar a que un error llegue a `UncaughtIntentErrors`. Puedes ajustar el
tiempo de espera en ambas funciones, por ejemplo con `awaitIdle(owner = viewModel, timeout = 2.seconds)`.

Si no quedan intents pendientes o la condición se cumple desde el inicio, la función correspondiente
vuelve sin suspender la corrutina. De lo contrario, mide el tiempo real con `Dispatchers.Default`.
Así, si el repositorio usa `withContext(context = Dispatchers.Default)`, el reloj virtual no agota
el plazo mientras el intent espera a otro hilo. Durante la espera, `runTest` puede adelantar el
reloj virtual y hacer que venzan los temporizadores del ViewModel.

## Temporizadores

`viewModelScope` usa el dispatcher de la prueba. Por eso puedes controlar los subestados con duración
limitada (`enable(duration = …)`), `singleJobHandler()` y los `delay` que usan ese dispatcher con
`advanceTimeBy` y `runCurrent`, sin esperar en tiempo real.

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

El ejemplo supone que `Save` activa `Saved` durante dos segundos. `advanceTimeBy` se detiene justo antes
de ejecutar las tareas programadas para el instante final. Por eso la prueba avanza 2001 ms y cubre
los dos segundos completos.

Comprueba el subestado mientras siga activo. Si el intent no se suspende, hazlo de inmediato.
Si llamas a `awaitIdle` o `awaitCondition`, `runTest` puede adelantar el reloj hasta que venza el plazo.

`enable()` identifica el subestado por la clase concreta del valor, aunque lo declares con un supertipo.
En el ejemplo, observa `EditorUiSubstate.Saved`. Para identificarlo por el supertipo, llama a
`enableUiSubstate(kClass = Supertype::class, value = value)` en el ViewModel y observa ese supertipo en la prueba.

## Errores no atrapados

Kore inicia los intents en el orden en que llegan. Si una acción se suspende, la siguiente puede
empezar mientras la primera espera. Una excepción que escapa de una `@Action` no hace fallar la
prueba por sí sola ni detiene los demás intents. Kore la envía a `UncaughtIntentErrors`, que por
defecto imprime la traza. Esto incluye los errores por tiempo de espera dentro de una acción si
su corrutina sigue activa. Cancelar el propio intent no cuenta como error.

Para comprobar los errores, instala una función que los registre y quítala al terminar. Como todas
las pruebas comparten `UncaughtIntentErrors`, ejecuta en serie las que cambien esa función. La lista
del ejemplo supone que los errores llegan de uno en uno. Si varios hilos pueden informar errores a
la vez, usa una estructura de datos que admita escrituras simultáneas.

```kotlin
private val errors = mutableListOf<Throwable>()

@BeforeTest fun setUp() = UncaughtIntentErrors.install { errors += it }

@AfterTest fun tearDown() = UncaughtIntentErrors.uninstall()
```

## Lo que hay que saber

- **`runKoreTest` no cambia `Dispatchers.Main`.** Kore ejecuta `viewModelScope` y los intents con
  `DispatcherProvider`. Si tu código usa `Dispatchers.Main` directamente o mediante un `ViewModel`
  de AndroidX sin un ámbito propio, llama a `Dispatchers.setMain(StandardTestDispatcher())` antes
  de `runKoreTest` y a `Dispatchers.resetMain()` al terminar. Ambas funciones son experimentales.
  Agrega `@OptIn(ExperimentalCoroutinesApi::class)` a esa prueba y a las que usen
  `UnconfinedTestDispatcher` directamente.
- **Una corrutina puede cambiar de hilo.** Después de una suspensión, continúa en el hilo que la
  reanuda. Para comprobar qué se ejecuta en `main`, asigna a `KoreDispatchers.provider` un
  `DispatcherProvider` con su propio `StandardTestDispatcher`. Usa el mismo `testScheduler`
  que `runTest` y otro dispatcher. Restaura el proveedor al terminar.
- **Al salir del bloque, `runTest` ejecuta las tareas pendientes del reloj virtual.** Si una
  corrutina de `viewModelScope` repite un `delay` indefinidamente, por ejemplo para hacer consultas
  periódicas, la prueba no termina. Cancela el ámbito al final del bloque con
  `viewModel.viewModelScope.cancel()` y la extensión de AndroidX.
- **Todo el proceso comparte `KoreDispatchers.provider`.** Ejecuta en serie las pruebas que lo cambian.

## Probar la pantalla

`kore new screen` genera la prueba del ViewModel y otra de la pantalla. Declara las constantes
en el objeto `<X>Tags` junto a `<X>Screen`. El tag identifica un control de Compose y queda fuera
del contrato MVI. Usa `<screen>.<element>` en minúsculas, por ejemplo `notes.add`, y agrega el
ID estable para filas repetidas, como `notes.delete.1`. Aplica `Modifier.testTag(tag = NotesTags.ADD)`
al botón. Usa el texto para comprobar lo que ve el usuario. Los tags no cambian con el idioma.

Cada componente declara los tags de los controles que crea. El chat de Kore encapsula sus botones
y su campo de entrada sin exponer tags. Por eso `AppChatTest` usa el texto de los botones y la
descripción accesible del campo. Si cambia el idioma, revisa esos selectores.

Importa `androidx.compose.ui.test.v2.runComposeUiTest` para que Compose encole las corrutinas de la prueba.
`Stateful<VM>` reutiliza el ViewModel de la entrada de navegación solo si coinciden el
`ViewModelStoreOwner` y la clase exacta. En los demás casos, lo busca con `koinViewModel`, salvo
en `ScreenPreview`, que proporciona los datos de la vista previa directamente.

En `commonTest` del módulo de la feature, define una función auxiliar por ViewModel. Crea la
instancia con `SavedStateHandle`, los casos de uso reales y un mock del repositorio que crees con Mokkery.
Luego llama a `bindKoreIntents` con la función de despacho que genera KSP. Usa la misma función
auxiliar en la prueba unitaria y en la de pantalla, como hace el ejemplo de escritorio con
`notesViewModel(repository = repository)`.
Solo la prueba de pantalla registra la instancia en Koin y llama a `stopKoin()` en `@AfterTest`.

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

`waitForIdle()` espera a que Compose termine su trabajo. Para esperar a una corrutina del ViewModel,
usa `waitUntil` con una condición observable y un tiempo límite. No anides `runKoreTest` dentro de
`runComposeUiTest`. Ejecuta en serie las pruebas que usan la instancia global de Koin. Llama a
`stopKoin()` en `@AfterTest` para cerrar Koin aunque falle una aserción.

Para probar la navegación, inicia la app con `startKore()` y `setContent { App() }`, pulsa el control
y comprueba el destino visible. El complemento genera `KoreStart.kt` en la app y KSP genera `koreModules`.
`startKore()` carga esos módulos después de aplicar la configuración inicial. Como la feature no
tiene acceso al código de arranque de la app, usa su propio módulo de Koin para las pruebas.

`kore init` declara Compose UI Test y el runtime de escritorio en el proyecto generado. En
`androidHostTest` de la app compartida agrega Robolectric, Activity Compose y JUnit, y activa
`isIncludeAndroidResources` en `withHostTest`. La prueba monta `App()` en una `ComponentActivity`
y comprueba que Compose recibe el idioma configurado. Las pruebas de escritorio cubren las interacciones.
Gradle agrega esas dependencias solo a los conjuntos de fuentes que las necesitan. `testing()` incluye `kore-test`
sin añadir Compose ni Robolectric a `commonTest`.

## Integración de datos

Prueba la capa de datos real en `data/src/commonTest`. Si hay repositorio, empieza por su contrato.
`kore new repository` genera `<X>RepositoryIntegrationTest` con el almacén real en memoria.
Si usas una base de datos, crea una en memoria por prueba.

Si no tienes repositorio, empieza por la fuente de datos remota. `kore new api` genera
`<X>RemoteDSIntegrationTest` tanto si la feature tiene repositorio como si no. También agrega a la
interfaz el comentario `// kore:test api v3`, que le indica a la CLI qué prueba generar.

Para crear la API en la feature `profile`, ejecuta `kore new api profile Profile`, igual que en CI.
Si quieres regenerar la prueba, ejecuta `kore new test profile ProfileRemoteDS --force`. Este comando
sobrescribe el archivo de prueba.

Simula el servidor con `fakeHttpClient`. Para probar una respuesta correcta, comprueba que `request.method` es
`HttpMethod.Get` y que `request.url.encodedPath` es `/items`. Devuelve JSON con
`Content-Type: application/json` y compara `Output.Success` con la lista de modelos esperada.
Así compruebas que la implementación de `@RemoteDS` que genera Kore decodifica el DTO y aplica
el mapeador real. Si el servidor devuelve un error HTTP, verifica el tipo de error y el código de respuesta.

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

Usa `fakeHttpClient` para simular respuestas sin conexión. La función usa `MockEngine` de Ktor,
configura la negociación de contenido para JSON y usa `expectSuccess = true` por defecto.
Cierra el cliente en un bloque `finally`.

Si la fuente declara `@RemoteDS(client = "status")`, registra el cliente en un módulo de prueba con
`single(named("status")) { client }` o pásaselo al proveedor con ese nombre. En la
[prueba del cliente con nombre](../fixtures/app/src/commonTest/kotlin/com/keltam/kore/fixtures/app/WiringTest.kt#L175),
Koin recibe `StatusClientConfig(client = client)` para que el proveedor con
`@HttpClientInstance(name = STATUS_CLIENT)` use el cliente de prueba.
