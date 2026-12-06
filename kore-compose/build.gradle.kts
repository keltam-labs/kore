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
            languageSettings.optIn("com.gucodero.kore.KoreInternalApi")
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
        // Los tests que dibujan Compose corren solo en escritorio: ver «Tests de Compose» en el plan.
        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.ui.test)
            }
        }
    }
}

// El plugin de Compose exige un binario ejecutable en js y wasmJs para correr ahí tests de UI. Este módulo no los
// tiene (los tests que dibujan Compose corren solo en escritorio), así que el chequeo no aplica.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
