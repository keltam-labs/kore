import composeDesktopTests
import disableWebComposeTestChecks

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

description = "Kore: typed destinations and Navigation Compose hosts"

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore-spec"))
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
    }
}

composeDesktopTests(compose.dependencies.desktop.currentOs)
disableWebComposeTestChecks()
