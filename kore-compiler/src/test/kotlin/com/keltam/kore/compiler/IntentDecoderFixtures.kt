package com.keltam.kore.compiler

import com.tschuchort.compiletesting.SourceFile

internal fun serializableSource(saveAnnotation: String = "@Serializable") = SourceFile.kotlin(
    name = "SerializableFeature.kt",
    contents = """
        package serial
        import androidx.lifecycle.SavedStateHandle
        import com.keltam.kore.*
        import kotlinx.serialization.Serializable
        import kotlinx.serialization.SerialName
        import kotlinx.serialization.Transient

        @Serializable
        sealed interface Intent : UiIntent {
            sealed interface Edit : Intent

            @Serializable
            data object Ping : Edit

            $saveAnnotation
            @SerialName("save-note")
            data class Save(
                @SerialName("note_title") val title: String,
                @Transient val cached: String = "",
                val category: String = "general",
            ) : Edit
        }

        data class State(val handled: List<String> = emptyList()) : UiState

        @KoreModel
        class SerialViewModel(handle: SavedStateHandle) :
            KoreViewModel<State, Intent, UiEffect>(handle, { State() }) {
            @Action(Intent.Edit::class)
            fun handle(intent: Intent.Edit) {
                val result = when (intent) {
                    Intent.Ping -> "ping"
                    is Intent.Save -> intent.title + ":" + intent.category
                }
                setUiState { copy(handled = handled + result) }
            }
        }

        object Check {
            fun run(): String = com.keltam.kore.generated.KoreSpec_serial.json
        }
    """.trimIndent(),
)

internal fun dispatchCheck() = SourceFile.kotlin(
    name = "DispatchCheck.kt",
    contents = """
    package serial

    import androidx.lifecycle.SavedStateHandle
    import androidx.lifecycle.viewModelScope
    import com.keltam.kore.DispatcherProvider
    import com.keltam.kore.KoreDispatchers
    import com.keltam.kore.generated.KoreModule_serial
    import kotlinx.coroutines.Dispatchers
    import kotlinx.coroutines.cancel
    import kotlinx.serialization.ExperimentalSerializationApi
    import kotlinx.serialization.json.*
    import org.koin.dsl.koinApplication
    import org.koin.dsl.module

    object DispatchCheck {
        @OptIn(ExperimentalSerializationApi::class)
        fun run(): String {
            val previous = KoreDispatchers.provider
            KoreDispatchers.provider = object : DispatcherProvider {
                override val main = Dispatchers.Unconfined
            }
            try {
                val app = koinApplication {
                    modules(module { factory { SavedStateHandle() } }, KoreModule_serial.module)
                }
                try {
                    val viewModel = app.koin.get<SerialViewModel>()
                    try {
                        val intents = Json.parseToJsonElement(Check.run()).jsonObject
                            .getValue("modules").jsonArray.single().jsonObject
                            .getValue("viewModels").jsonArray.single().jsonObject
                            .getValue("intents").jsonArray.map { it.jsonObject }
                        val descriptor = Intent.Save.serializer().descriptor
                        val expectedFields = (0 until descriptor.elementsCount).associate {
                            descriptor.getElementName(it) to !descriptor.isElementOptional(it)
                        }
                        for (intent in intents) {
                            val type = intent.getValue("type").jsonPrimitive.content
                            val fields = intent.getValue("fields").jsonArray.associate {
                                val field = it.jsonObject
                                field.getValue("name").jsonPrimitive.content to
                                    field.getValue("required").jsonPrimitive.boolean
                            }
                            if (type == descriptor.serialName) check(fields == expectedFields)
                            val payload = buildJsonObject {
                                fields.filterValues { it }.keys.forEach { put(it, "Nota") }
                            }
                            viewModel.dispatch(type, payload.toString())
                        }
                        return viewModel.uiState.handled.joinToString(",")
                    } finally {
                        viewModel.viewModelScope.cancel()
                    }
                } finally {
                    app.close()
                }
            } finally {
                KoreDispatchers.provider = previous
            }
        }
    }
    """.trimIndent(),
)
