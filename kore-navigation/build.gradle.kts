plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

description = "Kore: destinos tipados y hosts de Navigation Compose"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore-compose"))
            api(libs.navigation.compose)
            api(libs.kotlinx.serialization.json)
            implementation(libs.compose.foundation)
        }
        val jsMain by getting {
            dependencies { implementation(libs.kotlinx.browser) }
        }
        val wasmJsMain by getting {
            dependencies { implementation(libs.kotlinx.browser) }
        }
        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.ui.test)
            }
        }
    }
}

// Las pruebas de interfaz de este módulo corren únicamente en escritorio.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
