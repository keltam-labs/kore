package com.keltam.kore.compiler

import com.tschuchort.compiletesting.SourceFile

internal fun featureSource(
    pkg: String,
    description: String = "",
) = SourceFile.kotlin(
    name = "Feature.kt",
    contents = """
        package $pkg
        import androidx.lifecycle.SavedStateHandle
        import com.keltam.kore.*

        data class State(val title: String = "") : UiState {
            val computed get() = title
            val delegated by lazy { title }
            private val hidden = title
        }
        sealed interface Intent : UiIntent {
            sealed interface Edit : Intent
            @Description("$description")
            data class Save(val title: String, val tags: List<String?>) : Edit
        }
        sealed interface Effect : UiEffect { data object Saved : Effect }

        @KoreModel
        class NotesViewModel(handle: SavedStateHandle) :
            KoreViewModel<State, Intent, Effect>(handle, { State() }) {
            data object Confirm : UiSubstate
            @Action(Intent.Edit::class)
            fun save() {}
        }
    """.trimIndent(),
)
