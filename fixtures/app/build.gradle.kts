// Unpublished processor test module (see fixtures/README.md).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("kore.kmp-fixture")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore"))
            implementation(project(":fixtures:feature"))
            implementation(project(":kore-networking"))
            implementation(project(":kore-compose"))
            implementation(libs.compose.material3)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(project(":kore-test"))
            implementation(libs.ktor.client.mock)
        }
    }
}

dependencies {
    // Run the processor once on commonMain. For a published Kore release, use the following dependency.
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
}

// Compose requires executable js and wasmJs binaries for UI tests. This module only renders Compose
// in desktop tests, so the check does not apply.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
