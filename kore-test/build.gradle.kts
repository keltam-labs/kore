plugins {
    id("kore.kmp-library")
}

description =
    "Kore: KoreViewModel test support (runKoreTest, awaitIdle, awaitCondition, collectUiEffects)"

kotlin {
    // On JS the default module name would be `kore-kore-test`, also used by the `:kore` test bundle that depends
    // on this artifact. One file overwrote the other and `:kore:jsBrowserTest` found no tests.
    js {
        outputModuleName.set("kore-test")
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":kore"))
            api(libs.ktor.client.mock)
            api(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            // api exposes runTest's TestResult returned by runKoreTest and the TestScope received by its block.
            api(libs.kotlinx.coroutines.test)
        }
    }
}
