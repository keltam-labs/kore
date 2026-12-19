import composeDesktopTests
import disableWebComposeTestChecks

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: la capa de Compose (Stateful, substates, ScreenPreview)"

kotlin {
    sourceSets {
        // OnInit y las previews usan la API interna de kore (isInitialized, markInitialized, initialize).
        all {
            languageSettings.optIn("com.keltam.kore.KoreInternalApi")
        }
        commonMain.dependencies {
            api(project(":kore"))
            // La API pública usa tipos de runtime (State, @Composable) y de ui (Dp).
            api(libs.compose.runtime)
            api(libs.compose.ui)
            // Stateful<VM> es inline y llama a koinViewModel(): quien lo usa compila contra koin-compose-viewmodel.
            api(libs.koin.compose.viewmodel)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
        }
    }
}

composeDesktopTests(compose.dependencies.desktop.currentOs)
disableWebComposeTestChecks()
