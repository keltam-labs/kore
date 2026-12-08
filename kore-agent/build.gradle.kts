plugins {
    id("kore.kmp-library")
    // kore-driver trae Compose: el plugin prepara Skiko para las pruebas de navegador.
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: agente embebido para operar la app"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore-driver"))
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
            // Ktor incluye el motor Js en las variantes JS y Wasm de core.
            api(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
        }
        named("androidMain").dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        matching { it.name == "iosMain" }.configureEach {
            dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }
        named("desktopMain").dependencies {
            implementation(libs.ktor.client.cio)
        }
    }
}

// Las pruebas no componen UI: Compose llega por kore-driver y no hace falta un binario JS ejecutable.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
