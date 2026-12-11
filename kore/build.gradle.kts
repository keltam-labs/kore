plugins {
    id("kore.kmp-library")
}

description = "Kore: las anotaciones y el runtime MVI (KoreViewModel, UiState, UiIntent, UiEffect, UiSubstate)"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore-annotations"))
            implementation(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
            api(libs.androidx.lifecycle.viewmodel)
            api(libs.androidx.lifecycle.viewmodel.savedstate)
            // api: el registro en Koin que genera kore-compiler los usa en el módulo de quien usa Kore.
            api(libs.koin.core)
            api(libs.koin.core.viewmodel)
        }
        // En JVM no hay `Dispatchers.Main` sin un módulo que lo dé: este lo pone en el hilo de eventos de Swing, que
        // es el de Compose Desktop. Sin él, el ViewModel no puede construirse en escritorio.
        named("desktopMain").dependencies {
            runtimeOnly(libs.kotlinx.coroutines.swing)
        }
        // Los tests de Kore usan el mismo soporte que publica kore-test para quien usa la librería.
        commonTest.dependencies {
            implementation(project(":kore-test"))
        }
        // Los tests usan lo marcado con `@KoreInternalApi` (bindKoreIntents, markInitialized), como el código generado.
        matching { it.name.endsWith("Test") }.configureEach {
            languageSettings.optIn("com.gucodero.kore.KoreInternalApi")
        }
    }
}
