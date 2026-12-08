plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

description = "Kore: consulta y operación de la app en proceso"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore-navigation"))
        }
        named("desktopTest").dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.ui.test)
            implementation(libs.compose.foundation)
        }
    }
}

tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
