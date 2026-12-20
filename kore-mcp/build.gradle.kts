import disableWebComposeTestChecks

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: MCP bridge for debuggable apps"

kotlin {
    sourceSets {
        commonTest.get().kotlin.srcDir(rootProject.file("kore-spec/src/testFixtures/kotlin"))
        commonMain.dependencies {
            api(project(":kore-driver"))
            implementation(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
            implementation("dev.whyoleg.cryptography:cryptography-core:0.6.0")
            implementation("dev.whyoleg.cryptography:cryptography-provider-optimal:0.6.0")
            implementation("dev.whyoleg.cryptography:cryptography-random:0.6.0")
            // WebSockets is part of ktor-client-core.
        }
        named("androidMain").dependencies { implementation(libs.ktor.client.cio) }
        matching { it.name == "iosMain" }.configureEach {
            dependencies { implementation(libs.ktor.client.darwin) }
        }
        named("desktopMain").dependencies { implementation(libs.ktor.client.cio) }
    }
}

disableWebComposeTestChecks()
