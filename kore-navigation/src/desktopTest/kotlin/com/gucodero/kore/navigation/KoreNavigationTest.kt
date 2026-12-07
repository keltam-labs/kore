package com.gucodero.kore.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.gucodero.kore.DestinationKind
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UncaughtIntentErrors
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.compose.OnNavigation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationTest {
    @AfterTest
    fun cerrarKoin() {
        UncaughtIntentErrors.uninstall()
        stopKoin()
    }

    @Test
    fun `el host reúne destinos y el ViewModel lee argumentos y valores predeterminados`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(7))) }
        onNodeWithText("7: Nueva").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(11, "Guardada"))) }
        onNodeWithText("11: Guardada").assertIsDisplayed()
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", Unit)) }
        onNodeWithText("7: Nueva").assertIsDisplayed()
    }

    @Test
    fun `singleTop reemplaza el ViewModel con argumentos nuevos y conserva la pila`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Ficha(0))) }
        onNodeWithText("0: Nueva").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(1))) }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        val anterior = runOnIdle { model }
        val entradaAnterior = runOnIdle { nav.previousBackStackEntry }
        runOnIdle { nav.apply(abrir(Ficha(1), NavOptions(singleTop = true))) }
        runOnIdle { assertSame(anterior, model) }
        runOnIdle { nav.apply(abrir(Ficha(2), NavOptions(singleTop = true))) }
        onNodeWithText("2: Nueva").assertIsDisplayed()
        runOnIdle {
            assertNotSame(anterior, model)
            assertSame(entradaAnterior, nav.previousBackStackEntry)
            nav.apply(NavCommand.Back("Modelo", "cerrar", null))
        }
        onNodeWithText("0: Nueva").assertIsDisplayed()
    }

    @Test
    fun `el destino generado consume órdenes del ViewModel`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Ficha(1))) }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrirAviso() }
        onNodeWithText("Aviso").assertIsDisplayed()
    }

    @Test
    fun `rechaza OnNavigation del usuario dentro del destino generado`() {
        iniciarKoin(registro(onFicha = { it.OnNavigation {} }))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent { KoreNavHost(Ficha(1)) }
                waitForIdle()
            }
        }
        assertEquals("KoreNavHost ya aplica la navegación de este ViewModel", error.message)
    }

    @Test
    fun `OnNavigation permite consumir órdenes fuera del host`() = runComposeUiTest {
        val model = Modelo(SavedStateHandle())
        val commands = mutableListOf<NavCommand>()
        setContent { model.OnNavigation { commands.add(it) } }
        runOnIdle { model.abrirAviso() }
        runOnIdle { assertEquals(abrir(Aviso), commands.single()) }
    }

    @Test
    fun `back conserva la entrada inicial`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", null)) }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { assertNull(nav.previousBackStackEntry) }
    }

    @Test
    fun `la hoja se cierra al tocar afuera y permanece al tocar adentro`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Hoja)) }
        val hoja = onNodeWithText("Hoja")
        runOnUiThread { hoja.performTouchInput { click() } }
        hoja.assertIsDisplayed()
        runOnUiThread { hoja.performTouchInput { click(Offset(center.x, -20f)) } }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true) }
    }

    @Test
    fun `un host propio combina destinos manuales y registrados y abre un diálogo`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            NavHost(nav, Inicio) {
                koreDestinations(Main, nav)
                composable<Manual> { BasicText("Manual") }
            }
        }
        runOnIdle { nav.apply(abrir(Manual)) }
        onNodeWithText("Manual").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Aviso)) }
        onNodeWithText("Aviso").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(nav.currentDestination) }
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", null)) }
        onNodeWithText("Manual").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Hoja)) }
        onNodeWithText("Hoja").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(nav.currentDestination) }
    }

    @Test
    fun `las órdenes aplican singleTop popUpTo atrás backTo y reemplazo de pila`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            nav.apply(abrir(Ficha(1)))
            nav.apply(abrir(Ficha(2), NavOptions(singleTop = true)))
            assertEquals(Ficha(2), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)

            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(3), NavOptions(popUpTo = NavOptions.PopUpTo(Ficha::class, true))))
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(NavCommand.BackTo("Modelo", "volver", Inicio::class, inclusive = false))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)

            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(4)))
            nav.apply(NavCommand.BackTo("Modelo", "volver", Seccion::class, inclusive = true))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
            nav.apply(abrir(Seccion))
            nav.apply(NavCommand.ReplaceAll("Modelo", "reemplazar", Ficha(5)))
            assertEquals(Ficha(5), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertNull(nav.previousBackStackEntry)
        }
    }

    @Test
    fun `restoreStack guarda y restaura las pilas de ambas entradas de menú`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            val restore = NavOptions(restoreStack = true)
            nav.apply(abrir(Ficha(3)))
            nav.apply(abrir(Seccion, restore))
            assertTrue(nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(abrir(Ficha(9)))
            nav.apply(abrir(Inicio, restore))
            assertEquals(Ficha(3), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(abrir(Seccion, restore))
            assertEquals(Ficha(9), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            nav.apply(NavCommand.Back("Modelo", "volver", null))
            assertTrue(nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(NavCommand.Back("Modelo", "volver", null))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
        }
    }

    @Test
    fun `una orden del mismo Navigator usa el grafo de la ruta para elegir entre dos hosts`() = runComposeUiTest {
        lateinit var model: Modelo
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        iniciarKoin(registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope {
                Row {
                    KoreNavHost(start = Inicio, navController = main)
                    KoreNavHost(host = Panel, start = PanelInicio, navController = panel)
                }
            }
        }
        runOnIdle { model.abrir(DetallePanel) }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertTrue(main.currentDestination?.hasRoute<Inicio>() == true)
            assertTrue(panel.currentDestination?.hasRoute<DetallePanel>() == true)
        }
    }

    @Test
    fun `el host principal recibe el destino alternativo en tamaño compacto`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registroHosts { model = it })
        setContent {
            CompositionLocalProvider(LocalKoreCompact provides true) { KoreNavHost(start = Inicio) }
        }
        runOnIdle { model.abrir(DetallePanel) }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
    }

    @Test
    fun `cambiar a compacto conserva ambas pilas y redirige la siguiente orden`() = runComposeUiTest {
        val compact = mutableStateOf(false)
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        lateinit var model: Modelo
        iniciarKoin(registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            CompositionLocalProvider(LocalKoreCompact provides compact.value) {
                KoreNavigationScope {
                    Row {
                        KoreNavHost(Inicio, main)
                        KoreNavHost(PanelInicio, panel, host = Panel)
                    }
                }
            }
        }
        runOnIdle { main.apply(abrir(Ficha(3))) }
        val ficha = runOnIdle { main.currentBackStackEntry }
        val inicio = runOnIdle { main.previousBackStackEntry }
        val panelInicio = runOnIdle { panel.currentBackStackEntry }
        runOnIdle { compact.value = true }
        runOnIdle {
            assertEquals(Ficha(3), main.currentBackStackEntry?.toRoute<Ficha>())
            assertSame(ficha, main.currentBackStackEntry)
            assertSame(inicio, main.previousBackStackEntry)
            assertSame(panelInicio, panel.currentBackStackEntry)
            model.abrir(DetallePanel)
        }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertSame(ficha, main.previousBackStackEntry)
            assertSame(panelInicio, panel.currentBackStackEntry)
        }
    }

    @Test
    fun `dos MainHost montados aíslan las órdenes de sus ViewModels`() = runComposeUiTest {
        lateinit var first: NavHostController
        lateinit var second: NavHostController
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { if (it.route<Ficha>().id == 1) model = it }))
        setContent {
            first = rememberNavController()
            second = rememberNavController()
            Row {
                KoreNavHost(Ficha(1), first)
                KoreNavHost(Ficha(2), second)
            }
        }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrir(Seccion) }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle { assertEquals(Ficha(2), second.currentBackStackEntry?.toRoute<Ficha>()) }
    }

    @Test
    fun `un MainHost anidado puede repetir la clave`() = runComposeUiTest {
        iniciarKoin(KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio") { KoreNavHost(Seccion) },
            destino<Seccion>("seccion") { BasicText("Host anidado") },
        )))
        setContent { KoreNavHost(Inicio) }
        onNodeWithText("Host anidado").assertIsDisplayed()
    }

    @Test
    fun `el router propaga errores del controlador y no los reporta`() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val registry = registroHosts {}
        iniciarKoin(registry)
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            val router = KoreHostRouter(registry) { false }
            val unmount = router.mount(MainHost, nav)
            try {
                assertFailsWith<IllegalArgumentException> { router.dispatch(nav, abrir(Manual)) }
                assertTrue(errors.isEmpty())
            } finally {
                unmount()
            }
        }
    }

    @Test
    fun `reporta el host sin montar y sigue atendiendo órdenes`() = runComposeUiTest {
        lateinit var model: Modelo
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registroHosts { model = it })
        setContent { KoreNavHost(start = Inicio) }
        runOnIdle { model.abrir(DetallePanel) }
        runOnIdle {
            assertTrue(errors.single().message.orEmpty().contains("no está montado"))
            model.abrir(Seccion)
        }
        onNodeWithText("Sección").assertIsDisplayed()
    }

    @Test
    fun `rechaza el inicio asignado a otro host`() {
        iniciarKoin(registroHosts {})
        val error = assertFailsWith<IllegalArgumentException> {
            runComposeUiTest {
                setContent { KoreNavHost(start = Inicio, host = Panel) }
                waitForIdle()
            }
        }
        assertTrue(error.message.orEmpty().contains("no pertenece al host"))
    }

    @Test
    fun `el ViewModel de la Shell cambia de entrada de menú con restoreStack`() = runComposeUiTest {
        iniciarKoin(KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConMarco) { BasicText("Sección") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val menu = koinViewModel<Modelo>()
                menu.NavigateWithKore()
                Row {
                    BasicText("Abrir sección", Modifier.clickable { menu.abrir(Seccion, restaurarPila = true) })
                    content()
                }
            }),
        ))
        setContent { KoreNavHost(Inicio) }

        onNodeWithText("Inicio").assertIsDisplayed()
        // Ejecuta el onClick en el hilo de UI con el dispatcher no confinado de runComposeUiTest.
        onNodeWithText("Abrir sección").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Inicio").assertDoesNotExist()
    }

    @Test
    fun `el host propio conserva su composición y reutiliza la Shell hasta NoShell`() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        var hosts = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConMarco) { BasicText("Sección") },
                destino<Manual>("fuera", graph = ConMarco, shell = null) { BasicText("Fuera") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val instance = remember { ++shells }
                Row { BasicText("Shell $instance"); content() }
            }),
        )
        iniciarKoin(registry)
        setContent {
            nav = rememberNavController()
            KoreShellHost(nav) {
                val instance = remember { ++hosts }
                BasicText("Host $instance")
                NavHost(nav, Inicio) { koreDestinations(ConMarco, nav, registry) }
            }
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Seccion)) }
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Manual)) }
        onNodeWithText("Fuera").assertIsDisplayed()
        onNodeWithText("Shell 1").assertDoesNotExist()
        onNodeWithText("Host 1").assertIsDisplayed()
        runOnIdle { nav.popBackStack() }
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Shell 2").assertIsDisplayed()
        onNodeWithText("Host 1").assertIsDisplayed()
        runOnIdle { assertEquals(1, hosts) }
    }

    @Test
    fun `un diálogo y una hoja de otro grafo conservan la instancia de Shell`() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Aviso>("aviso", DestinationKind.Dialog, ConTransicion) { BasicText("Aviso") },
                destino<Hoja>("hoja", DestinationKind.BottomSheet, ConTransicion) { BasicText("Hoja") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val instance = remember { ++shells }
                Row { BasicText("Shell $instance"); content() }
            }),
        )
        assertNull(registry.transition(registry.destinations[1]))
        assertNull(registry.transition(registry.destinations[2]))
        iniciarKoin(registry)
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Aviso)) }
        onNodeWithText("Aviso").assertIsDisplayed()
        onNodeWithText("Shell 1").assertExists()
        runOnIdle { nav.apply(abrir(Hoja)) }
        onNodeWithText("Hoja").assertIsDisplayed()
        onNodeWithText("Shell 1").assertExists()
        runOnIdle {
            nav.popBackStack()
            nav.popBackStack()
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { assertEquals(1, shells) }
    }

    @Test
    fun `el registro exige la Shell de un grafo aunque su única pantalla tenga NoShell`() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(listOf(destino<Inicio>("inicio", graph = ConMarco, shell = null) {}))
        }
        assertTrue(error.message.orEmpty().contains("Falta la implementación de Shell"))
    }

    @Test
    fun `aplica la transición de pantalla antes que la de grafo y la de host`() = runComposeUiTest {
        val events = mutableSetOf<String>()
        fun transition(label: String) = object : NavTransition {
            override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition {
                events += label
                return EnterTransition.None
            }
        }
        iniciarKoin(KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConTransicion) { BasicText("Sección") },
                destino<Manual>("pantalla", graph = ConTransicion, transition = AnimacionPantalla::class) { BasicText("Pantalla") },
                destino<Ficha>("ficha") { BasicText("Ficha") },
            ),
            transitions = listOf(
                KoreTransitionEntry(AnimacionGrafo::class, transition("grafo")),
                KoreTransitionEntry(AnimacionPantalla::class, transition("pantalla")),
            ),
        ))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(start = Inicio, navController = nav, transition = transition("host"))
        }
        fun comprobar(route: Any, text: String, expected: String) {
            runOnIdle { events.clear(); nav.apply(abrir(route)) }
            onNodeWithText(text).assertIsDisplayed()
            runOnIdle { assertEquals(setOf(expected), events) }
        }
        comprobar(Seccion, "Sección", "grafo")
        comprobar(Manual, "Pantalla", "pantalla")
        comprobar(Ficha(1), "Ficha", "host")
    }

    @Test
    fun `resuelve rutas seriales y distingue tipos desconocidos de JSON inválido`() {
        val registry = registro()
        assertEquals(KoreNavigationResult.Navigated(Ficha(7)), registry.resolveRoute("ficha", """{"id":7}"""))
        assertEquals(KoreNavigationResult.UnknownRoute, registry.resolveRoute("desconocida", "{"))
        val error = assertIs<KoreNavigationResult.InvalidArguments>(registry.resolveRoute("ficha", "{"))
        assertEquals("", error.violations.single().field)
    }

    @Test
    fun `un check del constructor se reporta como argumentos inválidos`() {
        val result = registro().resolveRoute("ficha", """{"id":-1}""")
        assertIs<KoreNavigationResult.InvalidArguments>(result)
        assertEquals("El id debe ser positivo o cero", result.violations.single().message)
    }

    @Test
    fun `el spec califica dos claves que comparten nombre simple`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val names = mapOf<KClass<*>, String>(
            Primero.Sesion::class to "Primero.Sesion",
            Segundo.Sesion::class to "Segundo.Sesion",
        )
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph), names)
        val guards = Json.parseToJsonElement(json).jsonObject.getValue("graphs").jsonArray.single()
            .jsonObject.getValue("guards").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("Primero.Sesion", "Segundo.Sesion"), guards)
    }

    @Test
    fun `el spec usa nombres integrados y recurre al nombre simple para claves sin registrar`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion)) {}
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        val result = Json.parseToJsonElement(json).jsonObject.getValue("graphs").jsonArray.single().jsonObject
        assertEquals("com.gucodero.kore.navigation.MainHost", result.getValue("host").jsonPrimitive.content)
        assertEquals("Sesion", result.getValue("guards").jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `el spec rechaza claves sin registrar con el mismo nombre simple`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val error = assertFailsWith<IllegalStateException> {
            koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        }
        assertTrue(error.message.orEmpty().contains("claves de navegación distintas con el mismo nombre: Sesion"))
    }

    private fun abrir(route: Any, options: NavOptions = NavOptions()) =
        NavCommand.Navigate("Modelo", "abrir", route, options)

    private fun iniciarKoin(registry: KoreDestinationRegistry = registro()) {
        startKoin {
            modules(module {
                single { registry }
                viewModel { Modelo(get()) }
            })
        }
    }

    private fun registro(onFicha: @Composable (Modelo) -> Unit = {}) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Ficha>("ficha") { model ->
                onFicha(model)
                val ficha = model.route<Ficha>()
                BasicText("${ficha.id}: ${ficha.titulo}")
            },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
            destino<Hoja>("hoja", DestinationKind.BottomSheet) { BasicText("Hoja") },
        ),
    )

    private fun registroHosts(onInicio: (Modelo) -> Unit) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { model -> onInicio(model); BasicText("Inicio") },
            destino<Ficha>("ficha") { model -> onInicio(model); BasicText("Ficha") },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
            destino<DetallePanel>("detalle-panel", graph = GrafoPanel) { BasicText("Detalle del panel") },
        ),
    )

    private inline fun <reified R : Any> destino(
        serialName: String,
        kind: DestinationKind = DestinationKind.Screen,
        graph: KoreGraph = Main,
        shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
        transition: KClass<out KoreTransitionKey>? = null,
        noinline screen: @Composable (Modelo) -> Unit,
    ): KoreDestination = KoreDestination(
        route = R::class,
        name = requireNotNull(R::class.qualifiedName),
        serialName = serialName,
        graph = graph,
        kind = kind,
        description = "",
        viewModel = Modelo::class,
        decode = { KoreNavigationResult.Navigated(Json.decodeFromString<R>(it)) },
        install = { nav, resolved -> koreDestination<R, Modelo>(kind, nav, resolved, screen) },
        shell = shell,
        transition = transition,
    )

    @Serializable internal data object Inicio
    @Serializable internal data class Ficha(val id: Int, val titulo: String = "Nueva") {
        init {
            check(id >= 0) { "El id debe ser positivo o cero" }
        }
    }
    @Serializable internal data object Seccion
    @Serializable internal data object Aviso
    @Serializable internal data object Hoja
    @Serializable internal data object Manual
    @Serializable internal data object PanelInicio
    @Serializable internal data object DetallePanel
    private object Panel : KoreHostKey
    private object GrafoPanel : KoreGraph(host = Panel, compactHost = MainHost)
    private object Marco : KoreShellKey
    private object ConMarco : KoreGraph(shell = Marco)
    private object AnimacionGrafo : KoreTransitionKey
    private object AnimacionPantalla : KoreTransitionKey
    private object ConTransicion : KoreGraph(transition = AnimacionGrafo)
    private object Primero { object Sesion : KoreGuardKey }
    private object Segundo { object Sesion : KoreGuardKey }
    private data object Estado : UiState
    private sealed interface Intent : UiIntent
    private class Modelo(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado }) {
        @OptIn(KoreInternalApi::class)
        fun abrirAviso() {
            abrir(Aviso)
        }

        @OptIn(KoreInternalApi::class)
        fun abrir(route: Any, restaurarPila: Boolean = false) {
            navigatorForAction(
                "Modelo", "abrir", setOf(Aviso::class, DetallePanel::class, Seccion::class), emptySet(),
            ).navigate(route) { if (restaurarPila) restoreStack() }
        }
    }
}
