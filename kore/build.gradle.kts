plugins {
    id("kore.kmp-library")
}

description = "Kore: annotations and MVI runtime (KoreViewModel, UiState, UiIntent, UiEffect, UiSubstate)"

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore-spec"))
            api(project(":kore-annotations"))
            implementation(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
            api(libs.androidx.lifecycle.viewmodel)
            api(libs.androidx.lifecycle.viewmodel.savedstate)
            // Generated Koin registrations in consumer modules use these API dependencies.
            api(libs.koin.core)
            api(libs.koin.core.viewmodel)
        }
        // The JVM needs a module providing `Dispatchers.Main`. Swing supplies the event thread used by Compose Desktop.
        // Without it, view model construction fails on desktop.
        named("desktopMain").dependencies {
            runtimeOnly(libs.kotlinx.coroutines.swing)
        }
        // Kore tests use the same support that kore-test publishes for library users.
        commonTest.dependencies {
            implementation(project(":kore-test"))
        }
        // Tests use `@KoreInternalApi` members (bindKoreIntents, markInitialized) just like generated code.
        matching { it.name.endsWith("Test") }.configureEach {
            languageSettings.optIn("com.keltam.kore.KoreInternalApi")
        }
    }
}
