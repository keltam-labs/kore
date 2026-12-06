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
// UI de Compose, así que el chequeo sobra. Quitar esta línea al agregar el primer test que renderice Compose (fase 3):
// con el chequeo apagado, ese test fallaría en jsBrowserTest y wasmJsBrowserTest sin el mensaje que explica la causa.
// Entonces, o se declara `binaries.executable()` en `js` y `wasmJs`, o se decide que esos tests no corren en navegador.
tasks.named { it.startsWith("checkComposeUiTestConfigurationFor") }.configureEach { enabled = false }
