package com.keltam.kore.driver

import com.keltam.kore.UiEffect
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationCause
import com.keltam.kore.navigation.KoreNavigationEvent
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreObservedRoute
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ToolContractTest {
    private val driver = KoreDriver(
        navigation = KoreNavigation(),
        specJson = driverSpec,
    )
    private val empty = JsonObject(content = emptyMap())
    private val route = KoreObservedRoute(
        type = "main",
        arguments = empty,
    )

    @BeforeTest
    fun setUpMain() {
        Dispatchers.setMain(dispatcher = UnconfinedTestDispatcher())
    }

    @AfterTest
    fun restoreMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun givenToolInputs_whenPublishingSchemas_thenFieldsAndRequiredKeysMatchInOrder() {
        val descriptors = mapOf(
            "kore_screen" to ScreenInput.serializer().descriptor,
            "kore_dispatch" to DispatchInput.serializer().descriptor,
            "kore_route" to RouteInput.serializer().descriptor,
            "kore_navigate" to NavigateInput.serializer().descriptor,
            "kore_back" to BackInput.serializer().descriptor,
            "kore_history" to HistoryInput.serializer().descriptor,
            "kore_spec" to SpecInput.serializer().descriptor,
        )
        assertEquals(
            expected = descriptors.keys.toList(),
            actual = driver.tools().map { it.name },
        )
        for (tool in driver.tools()) {
            val descriptor = descriptors.getValue(key = tool.name)
            val indices = 0 until descriptor.elementsCount
            assertEquals(
                expected = indices.map(transform = descriptor::getElementName),
                actual = tool.inputSchema
                    .getValue(key = "properties")
                    .jsonObject.keys
                    .toList(),
            )
            val required = indices.filterNot(predicate = descriptor::isElementOptional)
            assertEquals(
                expected = JsonArray(
                    content = required.map { JsonPrimitive(value = descriptor.getElementName(index = it)) },
                ),
                actual = tool.inputSchema["required"],
            )
        }
    }

    @Test
    fun givenMalformedInputs_whenCallingEachTool_thenRejectsEveryMismatch() = runTest {
        val invalid = """{"error":{"code":"invalid_arguments","message":"Arguments do not match the tool schema"}}"""
        val wrong =
            listOf(JsonNull, JsonPrimitive(value = 7), JsonPrimitive(value = false), JsonArray(content = emptyList()))
        val text = JsonPrimitive(value = "{}")
        for (tool in driver.tools()) {
            suspend fun reject(value: JsonElement) {
                assertEquals(
                    expected = invalid,
                    actual = driver
                        .call(
                            name = tool.name,
                            arguments = value,
                        ).toString(),
                    message = "${tool.name} $value",
                )
            }
            for (value in wrong + text) {
                reject(value = value)
            }
            val fields = tool.inputSchema
                .getValue(key = "properties")
                .jsonObject.keys
            val valid = fields.associateWith { if (it == "json") empty else text }
            reject(value = JsonObject(content = valid + ("extra" to text)))
            for (field in fields) {
                if (field != "host") {
                    reject(value = JsonObject(content = valid - field))
                }
                for (value in wrong + if (field == "json") text else empty) {
                    reject(value = JsonObject(content = valid + (field to value)))
                }
            }
        }
        assertEquals(
            expected = """{"error":{"code":"unknown_tool","message":"Tool 'missing' does not exist"}}""",
            actual = driver
                .call(
                    name = "missing",
                    arguments = JsonNull,
                ).toString(),
        )
    }

    @Test
    fun givenNestedJson_whenDecodingAndEncoding_thenKeepsNumberTextAndKeyOrder() {
        val fragment = """{"z":[null,1.00,1e-7,12345678901234567890123],"a":true}"""
        val input = decodeInput<NavigateInput>(
            value = Json.parseToJsonElement(string = """{"json":$fragment,"type":"main"}"""),
        )
        assertEquals(
            expected = fragment,
            actual = input.json.toString(),
        )
        val output = KoreObservedRoute(
            type = input.type,
            arguments = input.json,
        )
        assertEquals(
            expected = """{"type":"main","arguments":$fragment}""",
            actual = toolJson.encodeToJsonElement(value = output.toDto()).toString(),
        )
    }

    @Test
    fun givenEncodedNull_whenListingScreens_thenKeepsNullAndOmitsMissingMetadata() {
        val visible = KoreDriverScreen.Visible(
            host = MainHost,
            screen = "id",
            route = route,
            description = null,
            state = KoreDriverState.Encoded(
                value = JsonNull,
                shape = null,
            ),
            intents = listOf(
                element = KoreDriverIntent(
                    type = "open",
                    description = null,
                    inputSchema = null,
                    navigatesTo = emptyList(),
                ),
            ),
        )
        val output = ScreensOutput(
            screens = listOf(
                visible.toDto(hostName = "one"),
                KoreDriverScreen.Excluded(host = MainHost).toDto(hostName = "two"),
            ),
        )
        assertEquals(
            expected = """{"screens":[{"host":"one","screen":"id","route":{"type":"main","arguments":{}},""" +
                """"stateAvailable":true,"state":null,"intents":[{"type":"open","navigatesTo":[]}]},""" +
                """{"host":"two","excluded":true}]}""",
            actual = toolJson.encodeToString(value = output),
        )
    }

    @Test
    fun givenFirstAction_whenEncodingHistory_thenKeepsNullOriginAndActionMetadata() {
        val event = KoreNavigationEvent(
            host = MainHost,
            from = null,
            to = route,
            cause = KoreNavigationCause.Action,
            moment = Instant.fromEpochMilliseconds(epochMilliseconds = 0),
            viewModel = "Model",
            action = "open",
        )
        assertEquals(
            expected = """{"host":"main","from":null,"to":{"type":"main","arguments":{}},"cause":"Action",""" +
                """"moment":"1970-01-01T00:00:00Z","viewModel":"Model","action":"open"}""",
            actual = toolJson.encodeToString(value = event.toDto(hostName = "main")),
        )
    }

    @Test
    fun givenNavigationOutcomes_whenEncoding_thenDistinguishesAbsentAndNullRoutes() = runTest {
        val cases = listOf(
            null to """{"status":"navigated","excluded":true}""",
            KoreNavigationResult.Applied to """{"status":"navigated"}""",
            KoreNavigationResult.Cancelled to """{"status":"cancelled"}""",
            KoreNavigationResult.Navigated(route = Unit) to """{"status":"navigated","route":null}""",
            KoreNavigationResult.UnknownRoute to
                """{"error":{"code":"unknown_route","message":"The requested route is not registered"}}""",
        )
        for ((outcome, expected) in cases) {
            val result = KoreDriverNavigationResult(outcome = outcome)
            assertEquals(
                expected = expected,
                actual = result.toDriverJson(driver = driver).toString(),
            )
        }
    }

    private data object Changed : UiEffect

    @Test
    fun givenMixedOrders_whenEncodingDispatch_thenPreservesOnlyAvailableDetails() = runTest {
        val command = NavCommand.ReplaceAll(
            viewModel = "Model",
            action = "open",
            route = Unit,
        )
        val result = KoreDriverDispatchResult.Handled(
            state = KoreDriverState.Encoded(
                value = JsonNull,
                shape = null,
            ),
            effects = listOf(
                element = KoreDriverEffect(
                    effect = Changed,
                    content = KoreDriverEffectContent.NoEncoder,
                ),
            ),
            navigation = listOf(
                KoreDriverOrder(
                    command = command,
                    status = KoreOrderStatus.Rejected,
                    error = IllegalStateException("failed"),
                ),
                KoreDriverOrder(
                    command = command,
                    status = KoreOrderStatus.TimedOut,
                ),
                KoreDriverOrder(
                    command = null,
                    status = KoreOrderStatus.Applied,
                ),
                KoreDriverOrder(
                    command = NavCommand.Back(
                        viewModel = "Model",
                        action = "close",
                        result = null,
                    ),
                    status = KoreOrderStatus.Cancelled,
                ),
            ),
            error = null,
        )
        assertEquals(
            expected = """{"stateAvailable":true,"state":null,"effects":[{"type":"Changed"}],"navigation":[""" +
                """{"viewModel":"Model","action":"open","kind":"ReplaceAll","status":"rejected","route":null,""" +
                """"error":{"code":"execution","message":"failed"}},{"status":"timed_out"},{"status":"applied"},""" +
                """{"viewModel":"Model","action":"close","kind":"Back","status":"cancelled"}]}""",
            actual = result.toDriverJson(driver = driver).toString(),
        )
    }
}
