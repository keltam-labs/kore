import composeDesktopTests
import disableWebComposeTestChecks

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: Compose layer (Stateful, substates, ScreenPreview)"

kotlin {
    sourceSets {
        // OnInit and previews use Kore's internal API (isInitialized, markInitialized, initialize).
        all {
            languageSettings.optIn("com.keltam.kore.KoreInternalApi")
        }
        commonMain.dependencies {
            api(project(":kore"))
            // The public API uses runtime types (State, @Composable) and UI types (Dp).
            api(libs.compose.runtime)
            api(libs.compose.ui)
            // Stateful<VM> is inline and calls koinViewModel(), so callers compile against koin-compose-viewmodel.
            api(libs.koin.compose.viewmodel)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
        }
    }
}

composeDesktopTests(compose.dependencies.desktop.currentOs)
disableWebComposeTestChecks()
