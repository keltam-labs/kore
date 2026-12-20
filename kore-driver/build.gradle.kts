import composeDesktopTests
import disableWebComposeTestChecks

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

description = "Kore: query and operate an in-process app"

kotlin {
    sourceSets {
        commonTest.get().kotlin.srcDir(rootProject.file("kore-spec/src/testFixtures/kotlin"))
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
