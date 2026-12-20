package com.keltam.kore.compiler

import com.tschuchort.compiletesting.SourceFile

internal fun patternSource(fields: String) = SourceFile.kotlin(
    name = "Patterns.kt",
    contents = """
    package limits

    import com.keltam.kore.Length
    import com.keltam.kore.Pattern

    class Patterns(
        $fields
    )
    """.trimIndent(),
)

internal fun constrainedSource(invalid: Boolean = false) = SourceFile.kotlin(
    name = "Limits.kt",
    contents = """
    package limits

    import androidx.lifecycle.SavedStateHandle
    import com.keltam.kore.*
    import kotlinx.serialization.*
    import kotlinx.serialization.json.JsonNames

    @Serializable
    enum class Mode { @SerialName("quick") FAST, SLOW }

    @Serializable
    @JvmInline
    value class Odd(val value: Int)

    @Serializable
    @Description("Form section")
    data class Part(
        @SerialName("part~/name") @Length(min = 3, max = 3) ${if (invalid) """@Pattern("(?i)bad")""" else ""}
        private val name: String = "abc",
        val child: Part? = null,
    )

    @Serializable
    sealed interface Details {
        @Serializable
        @SerialName("text")
        data class Text(
            @Length(max = 3) @Pattern("X") val value: String,
            @Length(max = 1) @Pattern("\\s") val space: String = " ",
        ) : Details

        @Serializable
        sealed interface Options : Details {
            @Serializable
            data object Empty : Options
        }
    }

    interface Extension
    class VisibleExtension(@Min(1) val count: Int) : Extension

    @Serializable
    sealed interface Intent : UiIntent {
        @Serializable
        @SerialName("save")
        @Description("Save the form")
        @OptIn(ExperimentalSerializationApi::class)
        data class Save(
            ${if (invalid) "@Length @Min(2) @Max(1)" else "@Min(9007199254740993L) @Max(9007199254740994L)"}
            val id: Long,
            @DecimalMin(-1.5) @DecimalMax(${if (invalid) "Double.POSITIVE_INFINITY" else "2.5"}) val rating: Double,
            @JsonNames("legacyTitle")
            @Description("Visible title")
            @NotBlank
            @Length(max = 3)
            @Pattern("${if (invalid) "[" else "X"}")
            val title: String,
            @Size(min = ${if (invalid) -1 else 1}, max = 2) val labels: Set<String>,
            @Size(max = 1) val parts: List<Part?>,
            val lookup: Map<String, Part>,
            val mode: Mode,
            val enabled: Boolean,
            val odd: Odd,
            @DecimalMax(1.0) val ratio: Float? = null,
            @EncodeDefault(EncodeDefault.Mode.NEVER)
            @Length(max = 20) @Pattern("^[A-Z]\\d+$") val code: String = "invalid",
            @Transient val ignored: String = "",
            val details: Details? = null,
            @Polymorphic val extension: Extension? = null,
        ) : Intent
    }

    data class State(@Description("Received actions") val handled: Int = 0) : UiState
    sealed interface Effect : UiEffect

    @KoreModel
    class FormViewModel(handle: SavedStateHandle) : KoreViewModel<State, Intent, Effect>(handle, { State() }) {
        @Action(Intent.Save::class)
        fun save() = setUiState { copy(handled = handled + 1) }
    }

    object Check {
        fun run(): String = com.keltam.kore.generated.KoreSpec_limits.json
    }
    """.trimIndent(),
)

internal fun constraintDispatchCheck() = SourceFile.kotlin(
    name = "DispatchCheck.kt",
    contents = """
    package limits

    import androidx.lifecycle.SavedStateHandle
    import androidx.lifecycle.viewModelScope
    import com.keltam.kore.*
    import kotlinx.coroutines.Dispatchers
    import kotlinx.coroutines.cancel
    import org.koin.dsl.koinApplication
    import org.koin.dsl.module

    object DispatchCheck {
        fun run(): String {
            val previous = KoreDispatchers.provider
            KoreDispatchers.provider = object : DispatcherProvider {
                override val main = Dispatchers.Unconfined
            }
            val errors = mutableListOf<Throwable>()
            UncaughtIntentErrors.install { errors += it }
            val app = koinApplication {
                modules(module { factory { SavedStateHandle() } }, com.keltam.kore.generated.KoreModule_limits.module)
            }
            try {
                val vm = app.koin.get<FormViewModel>()
                try {
                    fun dispatch(
                        id: Long = 9007199254740993L, rating: Double = -1.5, title: String = "aX",
                        labels: String = "[\"a\"]", parts: String = "[{}]", lookup: String = "{}",
                        ratio: String = "null", code: String? = null, details: String = "null",
                        titleKey: String = "title",
                    ) {
                        vm.dispatch("save", "{\"id\":" + id + ",\"rating\":" + rating +
                            ",\"" + titleKey + "\":\"" + title + "\",\"labels\":" + labels + ",\"parts\":" + parts +
                            ",\"lookup\":" + lookup + ",\"mode\":\"quick\",\"enabled\":true,\"odd\":0" +
                            ",\"ratio\":" + ratio + ",\"details\":" + details + (code?.let { ",\"code\":\"" + it + "\"" } ?: "") + "}")
                    }

                    fun reject(vararg expected: Pair<String, String>) {
                        val error = errors.removeAt(0) as KoreIntentValidationException
                        check(error.type == "save")
                        check(error.violations.map { it.field to it.rule }.toSet() == expected.toSet()) {
                            error.violations.toString()
                        }
                        check(error.violations.all { it.message.startsWith("Must") })
                        check(vm.uiState.handled == 2)
                    }

                    dispatch(title = "X", details = "[\"text\",{\"value\":\"X\",\"space\":\"\\u001c\"}]")
                    dispatch(9007199254740994L, 2.5, "🙂aX", "[\"a\",\"b\"]", ratio = "1.0",
                        details = "[\"limits.Details.Options.Empty\",{}]")
                    check(vm.uiState.handled == 2)
                    dispatch(9007199254740992L, -1.6, "", "[]")
                    reject("/id" to "minimum", "/rating" to "minimum", "/title" to "minLength",
                        "/title" to "notBlank", "/labels" to "minItems")
                    dispatch(9007199254740995L, 2.6, "abcd", "[\"a\",\"b\",\"c\"]", "[{},null]")
                    reject("/id" to "maximum", "/rating" to "maximum", "/title" to "maxLength",
                        "/labels" to "maxItems", "/parts" to "maxItems")
                    dispatch(title = "\\u001c\u00a0", parts = "[{\"child\":{\"part~/name\":\"a\"}}]",
                        lookup = "{\"~k/\":{\"part~/name\":\"abcd\"}}")
                    reject("/title" to "notBlank", "/parts/0/child/part~0~1name" to "minLength",
                        "/lookup/~0k~1/part~0~1name" to "maxLength")

                    dispatch(code = "invalid")
                    reject("/code" to "pattern")
                    dispatch(labels = "[\"a\",\"a\",\"a\"]")
                    reject("/labels" to "maxItems")

                    dispatch(ratio = "1.25", code = "A0\\n")
                    reject("/ratio" to "maximum", "/code" to "pattern")

                    dispatch(details = "[\"text\",{\"value\":\"a\",\"space\":\"\\u0085\"}]")
                    reject("/details/1/value" to "pattern", "/details/1/space" to "pattern")
                    dispatch(title = "", titleKey = "legacyTitle")
                    check(errors.removeAt(0) is KoreIntentDecodingException)
                    check(vm.uiState.handled == 2)

                    with(vm) { Intent.Save(0, 0.0, "", emptySet(), emptyList(), emptyMap(), Mode.FAST, true, Odd(0)).exec() }
                    check(vm.uiState.handled == 3)
                    check(errors.isEmpty())
                    return "ok"
                } finally {
                    vm.viewModelScope.cancel()
                }
            } finally {
                app.close()
                UncaughtIntentErrors.uninstall()
                KoreDispatchers.provider = previous
            }
        }
    }
    """.trimIndent(),
)
