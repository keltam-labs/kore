plugins {
    id("kore.kmp-library")
}

description = "Kore: per-key queues for generated code"

kotlin {
    sourceSets {
        commonMain.dependencies {
            // CallQueues and the Koin module use KoreInternalApi.
            api(project(":kore-annotations"))
            implementation(libs.kotlinx.coroutines.core)
            api(libs.koin.core)
        }
    }
}
