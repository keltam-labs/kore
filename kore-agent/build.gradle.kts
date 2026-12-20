plugins {
    id("kore.kmp-library")
    // kore-driver brings in Compose. The plugin sets up Skiko for browser tests.
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: embedded agent for operating the app"

kotlin {
    sourceSets {
        commonTest.get().kotlin.srcDir(rootProject.file("kore-spec/src/testFixtures/kotlin"))
        commonMain.dependencies {
            api(project(":kore-driver"))
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
            // Ktor includes the Js engine in the JS and Wasm variants of core.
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

// Tests do not compose UI. Compose comes from kore-driver and no executable JS binary is needed.
disableWebComposeTestChecks()
