package com.keltam.kore.navigation

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.compose.LocalEntryViewModel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.reflect.KClass

internal fun openRoute(
    route: Any,
    options: NavOptions = NavOptions(),
) = NavCommand.Navigate(
    viewModel = "Model",
    action = "openRoute",
    route = route,
    options = options,
)

internal fun startTestKoin(
    registry: KoreDestinationRegistry = testRegistry(),
    bind: (Model) -> Unit = {},
) {
    startKoin {
        modules(
            modules = module {
                single { registry }
                viewModel { Model(handle = get()).also(block = bind) }
            },
        )
    }
}

internal fun testRegistry(onRecord: @Composable (Model) -> Unit = {}) = KoreDestinationRegistry(
    destinations = listOf(
        testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
        testDestination<RecordRoute>(
            serialName = "record",
            deepLink = "records/{id}",
        ) {
            val model = entryModel()
            onRecord(model)
            val record = model.route<RecordRoute>()
            BasicText(text = "${record.id}: ${record.title}")
        },
        testDestination<Section>(serialName = "section") { BasicText(text = "Section") },
        testDestination<Notice>(
            serialName = "notice",
            kind = DestinationKind.Dialog,
        ) { BasicText(text = "Notice") },
        testDestination<Sheet>(
            serialName = "sheet",
            kind = DestinationKind.BottomSheet,
        ) { BasicText(text = "Sheet") },
    ),
)

@OptIn(KoreInternalApi::class)
@Composable
internal fun entryModel(): Model = checkNotNull(value = LocalEntryViewModel.current).model as Model

@OptIn(KoreInternalApi::class)
internal inline fun <reified R : Any> testDestination(
    serialName: String,
    kind: DestinationKind = DestinationKind.Screen,
    graph: KoreGraph = Main,
    shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
    transition: KClass<out KoreTransitionKey>? = null,
    guards: List<KClass<out KoreGuardKey>> = emptyList(),
    deepLink: String? = null,
    noinline screen: @Composable () -> Unit,
): KoreDestination = KoreDestination(
    route = R::class,
    name = requireNotNull(value = R::class.qualifiedName),
    serialName = serialName,
    graph = graph,
    kind = kind,
    description = "",
    viewModel = Model::class,
    decode = { KoreNavigationResult.Navigated(route = Json.decodeFromString<R>(string = it)) },
    install = {
        nav,
        resolved,
        registry,
        ->
        koreDestination<R, Model>(
            kind = kind,
            navController = nav,
            transition = resolved,
            registry = registry,
            screen = screen,
        )
    },
    shell = shell,
    transition = transition,
    screenGuards = guards,
    deepLink = deepLink,
    routeDescriptor = kotlinx.serialization.serializer<R>().descriptor,
    readRoute = { it.toRoute<R>() },
    encodeRoute = {
        Json
            .encodeToJsonElement(
                serializer = kotlinx.serialization.serializer<R>(),
                value = it as R,
            ).jsonObject
    },
)

@Serializable internal data object Home

@Serializable internal data class RecordRoute(
    val id: Int,
    @SerialName(value = "titulo")
    val title: String = "New",
) {
    init {
        check(value = id >= 0) { "id must be positive or zero" }
    }
}

@Serializable internal data object Section

@Serializable internal data object Notice

@Serializable internal data object Sheet

@Serializable internal data object PanelHome

@Serializable internal data object PanelDetails

internal object Panel : KoreHostKey

internal object PanelGraph : KoreGraph(
    host = Panel,
    compactHost = MainHost,
)

internal object Frame : KoreShellKey

internal object WithFrame : KoreGraph(shell = Frame)

internal data object State : UiState

@Serializable internal data object Exit

internal object GraphGuard : KoreGuardKey

internal object ScreenGuard : KoreGuardKey

internal object ProtectedGraph : KoreGraph(guards = listOf(element = GraphGuard))

internal sealed interface Intent : UiIntent {
    data object Received : Intent

    data object Subsequent : Intent
}

internal class Model(
    handle: SavedStateHandle,
) : KoreViewModel<State, Intent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { State },
) {
    @OptIn(KoreInternalApi::class)
    fun goBack() {
        navigatorForAction(
            viewModel = "Model",
            action = "goBack",
            navigatesTo = emptySet(),
            returnsResult = emptySet(),
        ).back()
    }

    @OptIn(KoreInternalApi::class)
    fun openNotice() {
        openRoute(route = Notice)
    }

    @OptIn(KoreInternalApi::class)
    fun openRoute(
        route: Any,
        restoreBackStack: Boolean = false,
    ) {
        navigatorForAction(
            viewModel = "Model",
            action = "openRoute",
            navigatesTo = setOf(Notice::class, PanelDetails::class, Section::class),
            returnsResult = emptySet(),
        ).navigate(route = route) {
            if (restoreBackStack) {
                restoreStack()
            }
        }
    }
}

internal fun closeNavigation() {
    UncaughtIntentErrors.uninstall()
    stopKoin()
}
