plugins {
    id("kore.kmp-library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

description = "Kore: la capa de Compose (Stateful, substates, ScreenPreview)"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore"))
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.koin.compose.viewmodel)
        }
    }
}

// Compose exige un ejecutable JS y wasmJs para correr tests de UI de Compose en el navegador. Los tests de Kore no son de
// UI de Compose, así que el chequeo sobra.
tasks.named { it.startsWith("checkComposeUiTestConfigurationFor") }.configureEach { enabled = false }
