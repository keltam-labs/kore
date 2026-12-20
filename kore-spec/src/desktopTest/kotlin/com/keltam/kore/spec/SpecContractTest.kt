package com.keltam.kore.spec

import com.keltam.kore.spec.fixtures.driverSpec
import com.keltam.kore.spec.fixtures.emptyInputSchema
import com.keltam.kore.spec.fixtures.singleScreenSpec
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpecContractTest {
    @Test
    fun givenSpecFixtures_whenRoundTripped_thenPreserveAllValues() {
        val examples = File("../cli/testdata")
            .walkTopDown()
            .filter {
                it.isFile && it.extension == "json" && it.name.startsWith(prefix = "spec")
            }.toList()
        assertTrue(actual = examples.isNotEmpty())
        val fixtures = examples.associate { it.path to it.readText() } + mapOf(
            "driver" to driverSpec,
            "agent" to singleScreenSpec(route = "home"),
            "MCP" to singleScreenSpec(route = "Note"),
            "empty" to """{"schemaVersion":4,"modules":[]}""",
        )
        fixtures.forEach { (name, json) ->
            val encoded = encodeKoreSpec(spec = decodeKoreSpec(json = json))
            assertEquals(
                expected = KoreSpecJson.parseToJsonElement(string = json),
                actual = KoreSpecJson.parseToJsonElement(string = encoded),
                message = name,
            )
        }
    }

    private fun flagsSpec(
        dispatchable: String,
        driver: String,
    ): String = """
        {"schemaVersion":4,"modules":[{
          "id":"app","useCases":[],"repositories":[],"dataSources":[],"apis":[],"substates":[],
          "screens":[{"route":{"name":"Home","type":"home"},"graph":"Main","kind":"Screen",
            "description":"","viewModel":"Model","inputSchema":$emptyInputSchema,"driver":$driver}],
          "viewModels":[{"name":"Model","dispatchable":$dispatchable,"description":"",
            "uiState":{"name":"State","fields":[]},"effects":[],"substates":[],
            "intents":[{"name":"Open","type":"open","description":"","inputSchema":$emptyInputSchema,
              "fields":[{"name":"id","type":"Int","required":$dispatchable}],
              "action":{"name":"open","handles":"Open","driver":$driver,"navigates":$dispatchable,
                "navigatesTo":[],"returnsResult":[]}}]}]
        }]}
        """.trimIndent()

    @Test
    fun givenInvalidFlags_whenEncoding_thenDefaultRequiredAndOmitOptionalFlags() {
        val cases = listOf("\"true\"" to "\"false\"", "1" to "0", "null" to "null", "[]" to "{}")
        for ((dispatchable, driver) in cases) {
            val json = flagsSpec(
                dispatchable = dispatchable,
                driver = driver,
            )
            val spec = decodeKoreSpec(json = json)
            val model = spec.modules
                .single()
                .viewModels
                .single()
            assertNull(actual = model.dispatchable)
            assertNull(
                actual = model.intents
                    .single()
                    .fields
                    .single()
                    .required,
            )
            val encoded = encodeKoreSpec(spec = spec)
            assertTrue(actual = """"dispatchable":false""" in encoded)
            assertTrue(actual = """"required":false""" in encoded)
            assertFalse(actual = """"driver":""" in encoded)
            assertFalse(actual = """"navigates":""" in encoded)
        }
    }

    @Test
    fun givenExplicitFlags_whenEncoding_thenOnlyEmitAllowedConstants() {
        for (value in listOf(true, false)) {
            val json = flagsSpec(
                dispatchable = value.toString(),
                driver = value.toString(),
            )
            val spec = decodeKoreSpec(json = json)
            val original = spec.modules.single()
            val action = original.viewModels
                .single()
                .intents
                .single()
                .action
            assertEquals(
                expected = value,
                actual = original.screens
                    .orEmpty()
                    .single()
                    .driver,
            )
            assertEquals(
                expected = value,
                actual = action.driver,
            )
            assertEquals(
                expected = value,
                actual = action.navigates,
            )
            val encoded = encodeKoreSpec(spec = spec)
            val module = decodeKoreSpec(json = encoded).modules.single()
            val model = module.viewModels.single()
            val intent = model.intents.single()
            assertEquals(
                expected = value,
                actual = model.dispatchable,
            )
            assertEquals(
                expected = value,
                actual = intent.fields.single().required,
            )
            assertEquals(
                expected = if (value) null else false,
                actual = module.screens
                    .orEmpty()
                    .single()
                    .driver,
            )
            assertEquals(
                expected = if (value) null else false,
                actual = intent.action.driver,
            )
            assertEquals(
                expected = if (value) true else null,
                actual = intent.action.navigates,
            )
        }
    }

    // KORE_UPDATE_SPEC_FIXTURES=1 ./gradlew :kore-spec:desktopTest --rerun-tasks
    @Test
    fun givenKotlinModels_whenEncoding_thenMatchAllCliFixtures() {
        val directory = File("../cli/testdata/kotlin-spec")
        val fixtures = mutableMapOf(
            "empty" to KoreSpec(schemaVersion = 4),
            "defaults" to KoreSpec(
                schemaVersion = 4,
                modules = listOf(ModuleSpec(), populatedDefaults()),
            ),
            "flags" to KoreSpec(
                schemaVersion = 4,
                modules = listOf(element = flagVariants()),
            ),
        )
        for (name in listOf("notes", "raw", "graph")) {
            val source = File("../kore-compiler/src/test/resources/spec/$name.json").readText()
            // Only notes already includes the document's version wrapper.
            val document = if (name == "notes") source else """{"schemaVersion":4,"modules":[$source]}"""
            val spec = decodeKoreSpec(json = document)
            assertEquals(
                expected = KoreSpecJson.parseToJsonElement(string = document),
                actual = KoreSpecJson.parseToJsonElement(string = encodeKoreSpec(spec = spec)),
                message = name,
            )
            fixtures[name] = spec
        }
        fixtures.forEach { (name, spec) ->
            val file = directory.resolve(relative = "$name.json")
            val encoded = encodeKoreSpec(spec = spec) + "\n"
            if (System.getenv("KORE_UPDATE_SPEC_FIXTURES") == "1") {
                directory.mkdirs()
                file.writeText(text = encoded)
            }
            assertEquals(
                expected = file.readText(),
                actual = encoded,
                message = name,
            )
        }
        assertEquals(
            expected = fixtures.keys,
            actual = directory
                .listFiles()
                .orEmpty()
                .filter { it.extension == "json" }
                .map { it.nameWithoutExtension }
                .toSet(),
        )
    }

    private fun populatedDefaults(): ModuleSpec = ModuleSpec(
        screens = listOf(
            element = ScreenSpec(
                kind = ScreenKind.Screen,
                inputSchema = inputSchema,
            ),
        ),
        guards = listOf(element = GuardSpec()),
        shells = listOf(element = ShellSpec()),
        graphs = listOf(element = GraphSpec()),
        viewModels = listOf(
            ViewModelSpec(),
            ViewModelSpec(
                intents = listOf(
                    IntentSpec(inputSchema = inputSchema),
                    IntentSpec(
                        inputSchema = inputSchema,
                        fields = listOf(element = IntentFieldSpec()),
                    ),
                ),
            ),
        ),
        useCases = listOf(CallableSpec(), CallableSpec(params = listOf(element = FieldSpec()))),
        repositories = listOf(element = BindingSpec()),
        dataSources = listOf(element = BindingSpec()),
        apis = listOf(ApiSpec(), ApiSpec(endpoints = listOf(element = EndpointSpec()))),
        substates = listOf(ShapeSpec(), ShapeSpec(fields = listOf(element = FieldSpec()))),
    )

    private fun flagVariants(): ModuleSpec {
        val flags = listOf(null, false, true)
        val schema = KoreSpecJson
            .parseToJsonElement(
                string = $$"""{"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object",
                "description":"","properties":{"":{"enum":[null,true,1.0000000000000001,18446744073709551616]}},
                "required":["",""],"additionalProperties":false,"$defs":{"x":{"extra":42}}}""",
            ).jsonObject
        return ModuleSpec(
            screens = listOf(
                ScreenSpec(
                    kind = ScreenKind.Screen,
                    inputSchema = schema,
                    guards = emptyList(),
                ),
                ScreenSpec(
                    kind = ScreenKind.Dialog,
                    inputSchema = schema,
                    driver = false,
                    shell = ScreenShell.Override(key = null),
                    guards = listOf("", "A", "a"),
                ),
                ScreenSpec(
                    kind = ScreenKind.BottomSheet,
                    inputSchema = schema,
                    driver = true,
                    shell = ScreenShell.Override(key = ""),
                ),
            ),
            graphs = listOf(element = GraphSpec(guards = listOf("", ""))),
            viewModels = flags.map { flag ->
                ViewModelSpec(
                    dispatchable = flag,
                    intents = flags.map { navigates ->
                        IntentSpec(
                            inputSchema = schema,
                            fields = flags.map { IntentFieldSpec(required = it) },
                            action = ActionSpec(
                                driver = flag,
                                navigates = navigates,
                                navigatesTo = listOf(element = RouteSpec()),
                            ),
                        )
                    },
                )
            },
        )
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Test
    fun givenInvalidNestedLiteral_whenEncoding_thenRejectIt() {
        for (literal in listOf(JsonUnquotedLiteral(value = "0,1"), JsonPrimitive(value = Double.NaN))) {
            val properties = JsonObject(content = mapOf(pair = "x" to literal))
            val schema = JsonObject(content = inputSchema + ("properties" to properties))
            val screen = ScreenSpec(
                kind = ScreenKind.Screen,
                inputSchema = schema,
            )
            val module = ModuleSpec(screens = listOf(element = screen))
            assertFailsWith<IllegalArgumentException> {
                encodeKoreSpec(
                    spec = KoreSpec(
                        schemaVersion = 4,
                        modules = listOf(element = module),
                    ),
                )
            }
        }
    }

    @Test
    fun givenUnsupportedVersion_whenEncoding_thenRejectIt() {
        val error = assertFailsWith<IllegalArgumentException> {
            encodeKoreSpec(spec = KoreSpec(schemaVersion = 3))
        }
        assertEquals(
            expected = "Unsupported schemaVersion: 3. Expected 4.",
            actual = error.message,
        )
    }

    @Test
    fun givenInvalidScreen_whenEncoding_thenIdentifyModuleAndScreen() {
        val cases = mapOf(
            """"kind":"Screen"""" to "missing inputSchema",
            """"kind":"Future","inputSchema":$emptyInputSchema""" to "unknown screen kind",
            """"kind":"Screen","inputSchema":$emptyInputSchema,"guards":["Auth","Auth"]""" to "duplicate guards",
        )
        for ((fields, reason) in cases) {
            val screen = """{"route":{"name":"Home"},$fields}"""
            val json = """{"schemaVersion":4,"modules":[{"id":"app","screens":[$screen]}]}"""
            val spec = decodeKoreSpec(json = json)
            val error = assertFailsWith<IllegalArgumentException> { encodeKoreSpec(spec = spec) }
            assertEquals(
                expected = "Module app, screen Home: $reason.",
                actual = error.message,
            )
        }
    }

    @Test
    fun givenMissingIntentSchema_whenEncoding_thenIdentifyModuleAndIntent() {
        val model = """{"name":"Editor","intents":[{"name":"Save"}]}"""
        val json = """{"schemaVersion":4,"modules":[{"id":"notes","viewModels":[$model]}]}"""
        val spec = decodeKoreSpec(json = json)
        val error = assertFailsWith<IllegalArgumentException> { encodeKoreSpec(spec = spec) }
        assertEquals(
            expected = "Module notes, ViewModel Editor, intent Save: missing inputSchema.",
            actual = error.message,
        )
    }

    @Test
    fun givenInvalidInputSchemaHeaders_whenEncoding_thenRejectScreensAndIntents() {
        val invalidFields = listOf(
            $$"""{"$schema":"https://json-schema.org/draft/2019-09/schema"}""",
            """{"type":"string"}""",
            """{"properties":[]}""",
            """{"required":{}}""",
            """{"required":[1]}""",
            """{"additionalProperties":true}""",
            """{"additionalProperties":"false"}""",
            """{"description":null}""",
            $$"""{"$defs":[]}""",
            """{"oneOf":[]}""",
        )
        val invalid = invalidFields.map { fields ->
            JsonObject(content = inputSchema + KoreSpecJson.parseToJsonElement(string = fields).jsonObject)
        }
        val incomplete = inputSchema.keys.map { JsonObject(content = inputSchema - it) }
        for (schema in invalid + incomplete + JsonObject(content = emptyMap())) {
            val screen = """{"route":{"name":"Home"},"kind":"Screen","inputSchema":$schema}"""
            val model = """{"name":"Editor","intents":[{"name":"Save","inputSchema":$schema}]}"""
            val cases = mapOf(
                """"screens":[$screen]""" to "screen Home",
                """"viewModels":[$model]""" to "ViewModel Editor, intent Save",
            )
            for ((fields, location) in cases) {
                val json = """{"schemaVersion":4,"modules":[{"id":"app",$fields}]}"""
                val spec = decodeKoreSpec(json = json)
                val error = assertFailsWith<IllegalArgumentException> { encodeKoreSpec(spec = spec) }
                assertEquals(
                    expected = "Module app, $location: invalid inputSchema.",
                    actual = error.message,
                    message = schema.toString(),
                )
            }
        }
    }

    @Test
    fun givenValidInputSchemaHeader_whenEncoding_thenPreserveNestedKeywords() {
        val schema = $$"""
            {"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object","description":"Edit",
             "properties":{"item":{"$ref":"#/$defs/Item"}},"required":["item"],"additionalProperties":false,
             "$defs":{"Item":{"oneOf":[true,{}],"x-extra":42}}}
        """.trimIndent()
        val screen = """{"kind":"Screen","inputSchema":$schema}"""
        val json = """{"schemaVersion":4,"modules":[{"id":"app","screens":[$screen]}]}"""
        val encoded = encodeKoreSpec(spec = decodeKoreSpec(json = json))
        val module = decodeKoreSpec(json = encoded).modules.single()
        assertEquals(
            expected = KoreSpecJson.parseToJsonElement(string = schema).jsonObject,
            actual = module.screens
                .orEmpty()
                .single()
                .inputSchema,
        )
    }

    @Test
    fun givenPreciseNumbers_whenRoundTripped_thenPreserveScreenAndIntentSchemaLiterals() {
        val decimal = "1.0000000000000001"
        val integer = "18446744073709551616"
        val properties = KoreSpecJson.parseToJsonElement(
            string = """{"x":{"minimum":$decimal,"maximum":$integer,"enum":[$decimal,$integer,"$integer"]}}""",
        )
        val schema = JsonObject(content = inputSchema + ("properties" to properties))
        val json = """
            {"schemaVersion":4,"modules":[{"id":"app",
             "screens":[{"kind":"Screen","inputSchema":$schema}],
             "viewModels":[{"intents":[{"inputSchema":$schema}]}]}]}
        """.trimIndent()
        val encoded = encodeKoreSpec(spec = decodeKoreSpec(json = json))
        val module = decodeKoreSpec(json = encoded).modules.single()
        val screen = module.screens.orEmpty().single()
        val intent = module.viewModels
            .single()
            .intents
            .single()
        assertEquals(
            expected = schema.toString(),
            actual = screen.inputSchema.toString(),
        )
        assertEquals(
            expected = schema.toString(),
            actual = intent.inputSchema.toString(),
        )
    }

    @Test
    fun givenOpenOrMissingInputSchema_whenEncoding_thenPreservesItsPresenceAndKeywords() {
        val schema = """{"additionalProperties":{"type":"integer"},"oneOf":[true,{}],"x-extra":42}"""
        for (fields in listOf("{}", """{"inputSchema":$schema}""")) {
            val screen = KoreSpecJson.decodeFromString<ScreenSpec>(string = fields)
            val intent = KoreSpecJson.decodeFromString<IntentSpec>(string = fields)
            val expected = KoreSpecJson.parseToJsonElement(string = fields).jsonObject["inputSchema"]
            assertEquals(
                expected = expected,
                actual = KoreSpecJson.encodeToJsonElement(value = screen).jsonObject["inputSchema"],
            )
            assertEquals(
                expected = expected,
                actual = KoreSpecJson.encodeToJsonElement(value = intent).jsonObject["inputSchema"],
            )
        }
    }

    @Test
    fun givenScreenOverrides_whenEncoding_thenDistinguishMissingNullAndNamedShells() {
        val screen = decodeKoreSpec(json = singleScreenSpec(route = "Home"))
            .modules
            .single()
            .screens
            .orEmpty()
            .single()
        val cases = mapOf(
            ScreenShell.Inherit to null,
            ScreenShell.Override(key = null) to "null",
            ScreenShell.Override(key = "Frame") to "\"Frame\"",
        )
        cases.forEach { (shell, expected) ->
            val value = screen.copy(shell = shell)
            val json = KoreSpecJson.encodeToString(value = value)
            val fields = KoreSpecJson.parseToJsonElement(string = json).jsonObject
            assertEquals(
                expected = expected,
                actual = fields["shell"]?.toString(),
            )
            assertEquals(
                expected = value,
                actual = KoreSpecJson.decodeFromString<ScreenSpec>(string = json),
            )
        }
    }

    @Test
    fun givenSchema_whenComparingDescriptors_thenMatchPropertiesAndRequiredFields() {
        val descriptors = mapOf(
            "module" to ModuleSpec.serializer().descriptor,
            "shell" to ShellSpec.serializer().descriptor,
            "screen" to ScreenSpec.serializer().descriptor,
            "graph" to GraphSpec.serializer().descriptor,
            "viewModel" to ViewModelSpec.serializer().descriptor,
            "intent" to IntentSpec.serializer().descriptor,
            "action" to ActionSpec.serializer().descriptor,
            "shape" to ShapeSpec.serializer().descriptor,
            "field" to FieldSpec.serializer().descriptor,
            "intentField" to IntentFieldSpec.serializer().descriptor,
            "callable" to CallableSpec.serializer().descriptor,
            "binding" to BindingSpec.serializer().descriptor,
            "api" to ApiSpec.serializer().descriptor,
            "endpoint" to EndpointSpec.serializer().descriptor,
        )
        for (file in listOf("../cli/kore-spec.schema.json", "../cli/testdata/contracts/kore-spec.schema.json")) {
            val root = KoreSpecJson.parseToJsonElement(string = File(file).readText()).jsonObject
            val definitions = root.getValue(key = "\$defs").jsonObject
            assertEquals(
                expected = definitions.keys - "inputSchema",
                actual = descriptors.keys,
            )
            checkProperties(
                schema = root,
                descriptor = KoreSpec.serializer().descriptor,
            )
            descriptors.forEach { (name, descriptor) ->
                checkProperties(
                    schema = definitions.getValue(key = name).jsonObject,
                    descriptor = descriptor,
                )
            }
        }
    }

    // The descriptor only reports whether a field can be omitted when decoding.
    // Encoding catches missing `@EncodeDefault(ALWAYS)` annotations and those on optional keys.
    private inline fun <reified T> encodedKeys(value: T): Pair<String, Set<String>> =
        serializer<T>().descriptor.serialName to KoreSpecJson.encodeToJsonElement(value = value).jsonObject.keys

    private val inputSchema = KoreSpecJson.parseToJsonElement(string = emptyInputSchema).jsonObject

    private val emitted = mapOf(
        encodedKeys(value = KoreSpec(schemaVersion = 4)),
        encodedKeys(value = ModuleSpec()),
        encodedKeys(value = ShellSpec()),
        encodedKeys(
            value = ScreenSpec(
                kind = ScreenKind.Screen,
                inputSchema = inputSchema,
            ),
        ),
        encodedKeys(value = GraphSpec()),
        encodedKeys(value = ViewModelSpec(dispatchable = false)),
        encodedKeys(value = IntentSpec(inputSchema = inputSchema)),
        encodedKeys(value = ActionSpec()),
        encodedKeys(value = ShapeSpec()),
        encodedKeys(value = FieldSpec()),
        encodedKeys(value = IntentFieldSpec(required = false)),
        encodedKeys(value = CallableSpec()),
        encodedKeys(value = BindingSpec()),
        encodedKeys(value = ApiSpec()),
        encodedKeys(value = EndpointSpec()),
        encodedKeys(value = GuardSpec()),
        encodedKeys(value = RouteSpec()),
    )

    private fun checkProperties(
        schema: JsonObject,
        descriptor: SerialDescriptor,
    ) {
        val properties = schema.getValue(key = "properties").jsonObject
        val required = schema
            .getValue(key = "required")
            .jsonArray
            .map { it.jsonPrimitive.content }
            .toSet()
        assertEquals(
            expected = properties.keys,
            actual = descriptor.elementNames.toSet(),
            message = descriptor.serialName,
        )
        assertEquals(
            expected = required,
            actual = emitted.getValue(key = descriptor.serialName),
            message = descriptor.serialName,
        )
        descriptor.elementNames.forEachIndexed { index, name ->
            // Route and guard declarations are inline schemas, including route items in navigatesTo.
            val property = properties.getValue(key = name).jsonObject
            val items = property["items"]?.jsonObject
            val nested = items ?: property
            if ("properties" in nested) {
                val child = descriptor.getElementDescriptor(index = index)
                checkProperties(
                    schema = nested,
                    descriptor = if (items == null) child else child.getElementDescriptor(index = 0),
                )
            }
        }
    }

    @Test
    fun givenSparseSpec_whenDecoding_thenEmitsRequiredCollections() {
        val spec = decodeKoreSpec(json = """{"schemaVersion":4,"modules":[{"id":"app","future":true}]}""")
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[{"id":"app","viewModels":[],"useCases":[],""" +
                """"repositories":[],"dataSources":[],"apis":[],"substates":[]}]}""",
            actual = encodeKoreSpec(spec = spec),
        )
    }

    @Test
    fun givenSchemaVersions_whenDecoding_thenMatchCliValidation() {
        val versions = File("../cli/testdata/kotlin-spec/versions")
        val valid = versions.resolve(relative = "valid.jsonl").readLines()
        val invalid = versions.resolve(relative = "invalid.jsonl").readLines()
        assertTrue(actual = valid.isNotEmpty() && invalid.isNotEmpty())
        for (document in valid) {
            assertEquals(
                expected = KoreSpec(schemaVersion = 4),
                actual = decodeKoreSpec(json = document),
                message = document,
            )
        }
        for (document in invalid) {
            val error = assertFailsWith<IllegalArgumentException>(message = document) {
                decodeKoreSpec(json = document)
            }
            val version = KoreSpecJson.parseToJsonElement(string = document).jsonObject["schemaVersion"]
            assertEquals(
                expected = "Unsupported schemaVersion: $version. Expected 4.",
                actual = error.message,
            )
        }
    }
}
