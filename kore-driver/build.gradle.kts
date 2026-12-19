import composeDesktopTests
import disableWebComposeTestChecks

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
            implementation(libs.compose.foundation)
        }
    }
}

composeDesktopTests(compose.dependencies.desktop.currentOs)
disableWebComposeTestChecks()

tasks.named("desktopTest") {
    inputs.file(rootProject.file("cli/testdata/driver-tools.json"))
}
