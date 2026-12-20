// Unpublished processor test module (see fixtures/README.md).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    id("kore.kmp-fixture")
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore"))
            implementation(project(":kore-sync"))
            implementation(project(":kore-networking"))
        }
    }
}

dependencies {
    // Run the processor once on commonMain. For a published Kore release, use the following dependency.
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
}
